package com.competitivewords.app.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.R
import com.competitivewords.app.data.ActiveMatchSnapshot
import com.competitivewords.core.engine.ScoreBreakdownEntry
import com.competitivewords.core.engine.ScoreEntryKind
import com.competitivewords.core.engine.ScorePart
import com.competitivewords.core.engine.ThemeModeEngine
import com.competitivewords.core.model.*
import com.competitivewords.core.util.ShareLinkFormat
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackupThemeAndScoreDialogsRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    // -------------------------------------------------------------------------
    // 1. BackupExportPassphraseDialog & BackupRestorePassphraseDialog
    // -------------------------------------------------------------------------

    @Test
    fun backupExportPassphraseDialog_allowsBlankPassphraseExport() {
        val capturedPassphrase = AtomicReference<String?>("UNSET")
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    BackupExportPassphraseDialog(
                        onContinue = { chars -> capturedPassphrase.set(chars?.concatToString()) },
                        onDismiss = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val continueText = context.getString(R.string.backup_passphrase_continue)
        composeRule.onNodeWithText(continueText).assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertNull("Blank export should emit null passphrase", capturedPassphrase.get())
    }

    @Test
    fun backupExportPassphraseDialog_blocksMismatchAndEmitsMatchingPassphrase() {
        val capturedPassphrase = AtomicReference<String?>("UNSET")
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    BackupExportPassphraseDialog(
                        onContinue = { chars -> capturedPassphrase.set(chars?.concatToString()) },
                        onDismiss = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val continueText = context.getString(R.string.backup_passphrase_continue)
        val passLabel = context.getString(R.string.backup_passphrase_optional_label)
        val confirmLabel = context.getString(R.string.backup_passphrase_confirm_label)
        val mismatchText = context.getString(R.string.backup_passphrase_mismatch)

        composeRule.onNodeWithText(passLabel).performTextInput("vault99")
        composeRule.waitForIdle()
        composeRule.onNodeWithText(continueText).assertIsNotEnabled()

        // Typing mismatch shows error and keeps Continue disabled
        composeRule.onNodeWithText(confirmLabel).performTextInput("vault")
        composeRule.waitForIdle()
        composeRule.onNodeWithText(mismatchText).assertIsDisplayed()
        composeRule.onNodeWithText(continueText).assertIsNotEnabled()

        // Completing the match enables Continue and emits exact passphrase
        composeRule.onNodeWithText(confirmLabel).performTextInput("99")
        composeRule.waitForIdle()
        composeRule.onNodeWithText(continueText).assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals("vault99", capturedPassphrase.get())
    }

    @Test
    fun backupRestorePassphraseDialog_showsWrongErrorAndEmitsEnteredPassphrase() {
        val restored = AtomicReference<String?>(null)
        val dismissed = AtomicBoolean(false)
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    BackupRestorePassphraseDialog(
                        wrongPassphrase = true,
                        onRestore = { restored.set(it.concatToString()) },
                        onDismiss = { dismissed.set(true) }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val importBtn = context.getString(R.string.backup_import_btn)
        val wrongMsg = context.getString(R.string.backup_passphrase_wrong)
        val label = context.getString(R.string.backup_passphrase_label)

        composeRule.onNodeWithText(wrongMsg).assertIsDisplayed()
        composeRule.onNodeWithText(importBtn).assertIsNotEnabled()

        composeRule.onNodeWithText(label).performTextInput("my-backup-pass")
        composeRule.waitForIdle()
        composeRule.onNodeWithText(importBtn).assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals("my-backup-pass", restored.get())
    }

    // -------------------------------------------------------------------------
    // 2. CustomThemeDictionaryDialog
    // -------------------------------------------------------------------------

    @Test
    fun customThemeDictionaryDialog_validatesMinimumWordsAndSavesNewTheme() {
        val savedName = AtomicReference<String?>(null)
        val savedWords = AtomicReference<String?>(null)
        val savedEditId = AtomicReference<String?>("SENTINEL")
        val dismissed = AtomicBoolean(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    CustomThemeDictionaryDialog(
                        initialDictionary = null,
                        rackSize = 7,
                        onSave = { n, w, id ->
                            savedName.set(n)
                            savedWords.set(w)
                            savedEditId.set(id)
                        },
                        onDelete = null,
                        onDismiss = { dismissed.set(true) }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Initially cannot save with empty name & 0 words
        composeRule.onNodeWithTag("custom_theme_save_btn").assertIsNotEnabled()
        composeRule.onNodeWithTag("custom_theme_name_input").performTextInput("Space Pack")
        composeRule.waitForIdle()
        // Still disabled without enough words
        composeRule.onNodeWithTag("custom_theme_save_btn").assertIsNotEnabled()

        val validWords = (1..ThemeModeEngine.MIN_CUSTOM_WORDS + 2).joinToString("\n") { idx ->
            val letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
            "STAR${letters[idx % 26]}${letters[(idx * 3) % 26]}"
        }
        composeRule.onNodeWithTag("custom_theme_words_input").performTextInput(validWords)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("custom_theme_save_btn").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals("Space Pack", savedName.get())
        assertNotNull(savedWords.get())
        assertNull(savedEditId.get())
        assertTrue(dismissed.get())
    }

    @Test
    fun customThemeDictionaryDialog_editModeConfirmsTwoStepDelete() {
        val deletedId = AtomicReference<String?>(null)
        val dismissed = AtomicBoolean(false)
        val existing = ThemeModeEngine.CustomThemeDictionary(
            id = "custom-space-1",
            name = "Existing Theme",
            words = (1..ThemeModeEngine.MIN_CUSTOM_WORDS).map { i -> "WORD${'A' + (i % 26)}${'A' + ((i * 5) % 26)}" }
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    CustomThemeDictionaryDialog(
                        initialDictionary = existing,
                        rackSize = 7,
                        onSave = { _, _, _ -> },
                        onDelete = { deletedId.set(it) },
                        onDismiss = { dismissed.set(true) }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("custom_theme_delete_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("custom_theme_delete_confirm_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("custom-space-1", deletedId.get())
        assertTrue(dismissed.get())
    }

    // -------------------------------------------------------------------------
    // 3. PlayerScoreBreakdownDialog
    // -------------------------------------------------------------------------

    @Test
    fun playerScoreBreakdownDialog_switchesSeatsRendersCategoriesAndEmptyState() {
        val seats = listOf(
            PlayerSeat(0, "p1", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p2", "Bob", PlayerKind.HUMAN)
        )
        val scores = mapOf(0 to 41, 1 to 0)
        val entriesBySeat = mapOf(
            0 to listOf(
                ScoreBreakdownEntry(
                    turnNumber = 1,
                    seatIndex = 0,
                    kind = ScoreEntryKind.WORD_PLAY,
                    title = "QUARTZ",
                    totalDelta = 30,
                    parts = listOf(ScorePart("QUARTZ", 30))
                ),
                ScoreBreakdownEntry(
                    turnNumber = 2,
                    seatIndex = 0,
                    kind = ScoreEntryKind.STOLEN_WORD_GAIN,
                    title = "Stolen CAT",
                    totalDelta = 8,
                    note = "Snatched from Bob"
                ),
                ScoreBreakdownEntry(
                    turnNumber = 3,
                    seatIndex = 0,
                    kind = ScoreEntryKind.ITEM_BONUS,
                    title = "Bonus tile",
                    totalDelta = 5
                ),
                ScoreBreakdownEntry(
                    turnNumber = 4,
                    seatIndex = 0,
                    kind = ScoreEntryKind.ADJUSTMENT,
                    title = "Overtime penalty",
                    totalDelta = -2
                )
            ),
            1 to emptyList()
        )
        val dismissed = AtomicBoolean(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    PlayerScoreBreakdownDialog(
                        seats = seats,
                        scores = scores,
                        initialSeatIndex = 0,
                        entriesForSeat = { seat -> entriesBySeat[seat].orEmpty() },
                        onDismiss = { dismissed.set(true) }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("score_breakdown_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("QUARTZ").assertIsDisplayed()
        composeRule.onNodeWithText("41").assertExists()

        // Switch to Bob (empty entries)
        composeRule.onNodeWithTag("score_breakdown_seat_1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.score_breakdown_empty)).assertIsDisplayed()

        composeRule.onNodeWithText(context.getString(R.string.action_close)).performClick()
        composeRule.waitForIdle()
        assertTrue(dismissed.get())
    }

    // -------------------------------------------------------------------------
    // 4. SavedGamesFullDialog & ShareLinkFormatSelector
    // -------------------------------------------------------------------------

    @Test
    fun savedGamesFullDialog_listsHumanAndAiSnapshotsAndEvictsSelected() {
        val ruleset = Ruleset.classic().copy(boardWidth = 9, boardHeight = 9)
        val board = Board(9, 9, BoardTopology(), StartZone.forDimensions(9, 9), emptyMap())
        val humanSnap = ActiveMatchSnapshot(
            state = MatchState(
                matchId = "match-human",
                ruleset = ruleset.copy(name = "Human Duel"),
                board = board,
                seats = listOf(
                    PlayerSeat(0, "p1", "Alice", PlayerKind.HUMAN),
                    PlayerSeat(1, "p2", "Bob", PlayerKind.HUMAN)
                ),
                activeSeatIndex = 0,
                turnNumber = 5,
                racks = emptyMap(),
                rackCounts = mapOf(0 to 7, 1 to 7),
                remainingBagCount = 50,
                scores = mapOf(0 to 40, 1 to 32),
                consecutiveScorelessTurns = 0
            ),
            remainingBagTiles = emptyList(),
            connectionModeName = ConnectionMode.PASS_AND_PLAY.name
        )
        val aiSnap = ActiveMatchSnapshot(
            state = MatchState(
                matchId = "match-ai",
                ruleset = ruleset.copy(name = "Bot Practice"),
                board = board,
                seats = listOf(
                    PlayerSeat(0, "p1", "Alice", PlayerKind.HUMAN),
                    PlayerSeat(1, "ai-1", "Bot", PlayerKind.AI, aiTier = 5)
                ),
                activeSeatIndex = 0,
                turnNumber = 2,
                racks = emptyMap(),
                rackCounts = mapOf(0 to 7, 1 to 7),
                remainingBagCount = 70,
                scores = mapOf(0 to 12, 1 to 9),
                consecutiveScorelessTurns = 0
            ),
            remainingBagTiles = emptyList(),
            connectionModeName = ConnectionMode.PASS_AND_PLAY.name
        )
        val evictedId = AtomicReference<String?>(null)

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    SavedGamesFullDialog(
                        savedMatches = listOf(humanSnap, aiSnap),
                        localPlayerId = "p1",
                        onEvictAndContinue = { evictedId.set(it) },
                        onDismiss = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Human Duel").assertIsDisplayed()
        composeRule.onNodeWithText("Bot Practice").assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.saved_games_human_badge)).assertIsDisplayed()

        // Click the second Remove button (for Bot Practice)
        val removeNodes = composeRule.onAllNodesWithText(context.getString(R.string.saved_games_remove_btn))
        removeNodes[1].performClick()
        composeRule.waitForIdle()
        assertEquals("match-ai", evictedId.get())
    }

    @Test
    fun shareLinkFormatSelector_togglesDirectAndWebRedirectModes() {
        var useWeb by mutableStateOf(false)
        assertEquals(ShareLinkFormat.DIRECT_URI, currentShareLinkFormat(false))
        assertEquals(ShareLinkFormat.GITHUB_PAGES_HTTPS, currentShareLinkFormat(true))

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    ShareLinkFormatSelector(
                        useWebRedirect = useWeb,
                        onToggle = { useWeb = it },
                        tagPrefix = "test_share"
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.share_link_format_direct_hint)).assertIsDisplayed()

        composeRule.onNodeWithTag("test_share_web_chip").performClick()
        composeRule.waitForIdle()
        assertTrue(useWeb)
        composeRule.onNodeWithText(context.getString(R.string.share_link_format_web_hint)).assertIsDisplayed()

        composeRule.onNodeWithTag("test_share_direct_chip").performClick()
        composeRule.waitForIdle()
        assertFalse(useWeb)
    }
}
