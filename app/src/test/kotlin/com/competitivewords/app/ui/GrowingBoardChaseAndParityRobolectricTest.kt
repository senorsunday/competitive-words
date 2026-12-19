package com.competitivewords.app.ui

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.AppTestFixtures
import com.competitivewords.app.R
import com.competitivewords.app.data.LexiconPackRepository
import com.competitivewords.app.ui.theme.CompetitiveWordsTheme
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode
import com.competitivewords.core.model.LexiconRef
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrowingBoardChaseAndParityRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    private fun createViewModel(): AppViewModel = AppViewModel(
        application = app,
        authenticatedUid = "",
        authenticatedDisplayName = "Alice",
        authenticatedEmail = null
    )

    private fun setAppContent(content: @Composable () -> Unit) {
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides app.resources) {
                CompetitiveWordsTheme {
                    content()
                }
            }
        }
    }

    private fun englishRuleset(): Ruleset = Ruleset.classic().copy(
        id = "gb-chase-test",
        name = "Standard 15×15",
        languageCodes = listOf("en"),
        lexiconRefs = listOf(
            LexiconRef(
                id = LexiconPackRepository.BUNDLED_EN_ID,
                languageCode = "en",
                displayName = "English",
                sha256 = "",
                isUserImported = false
            )
        )
    )

    @Test
    fun growingBoardScreen_hardModeToggleRevealsChaseVariantAndUpdatesDescription() {
        val vm = createViewModel()
        setAppContent {
            val state by vm.uiState.collectAsState()
            GrowingBoardScreen(viewModel = vm, uiState = state, onBack = {})
        }
        composeRule.waitForIdle()

        // Hard mode starts OFF -> Outer Ring / Chase chips are hidden
        composeRule.onNodeWithTag("gb_hard_mode_switch")
            .performScrollTo()
            .assertIsOff()
        composeRule.onNodeWithTag("gb_hard_variant_outer").assertDoesNotExist()
        composeRule.onNodeWithTag("gb_hard_variant_chase").assertDoesNotExist()

        // Toggle Hard Mode ON -> both decay variants appear
        composeRule.onNodeWithTag("gb_hard_mode_switch").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gb_hard_mode_switch").assertIsOn()
        composeRule.onNodeWithTag("gb_hard_variant_outer").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("gb_hard_variant_chase").performScrollTo().assertIsDisplayed()

        // Select Chase variant -> Chase mode description appears
        composeRule.onNodeWithTag("gb_hard_variant_chase").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(app.getString(R.string.gb_chase_mode_desc)).assertExists()
    }

    @Test
    fun growingBoardViewModel_startsLiveChaseSessionAndScreenRendersChaseHudBadge() {
        val vm = createViewModel()
        vm.startGrowingBoardSession(
            mode = GrowingBoardMode.SOLO,
            playerCount = 1,
            humanCount = 1,
            hardModeDecay = true,
            decayStyle = DecayStyle.CHASE
        )

        val deadline = System.currentTimeMillis() + 8_000L
        while (vm.uiState.value.growingBoardSession == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(25)
        }

        val session = vm.uiState.value.growingBoardSession
        assertNotNull("Expected live Growing Board Chase session", session)
        assertTrue(session!!.hardModeDecay)
        assertTrue(session.isChaseDecay)
        assertEquals(DecayStyle.CHASE, session.effectiveDecayStyle)
        assertEquals("solo_chase", session.slotKey)

        setAppContent {
            val state by vm.uiState.collectAsState()
            GrowingBoardScreen(viewModel = vm, uiState = state, onBack = {})
        }
        composeRule.waitForIdle()

        val chipNodes = composeRule.onAllNodesWithText(
            app.getString(R.string.gb_chase_chip),
            substring = true
        ).fetchSemanticsNodes()
        assertTrue("Expected Chase chip in live GrowingBoardScreen HUD", chipNodes.isNotEmpty())
    }

    @Test
    fun growingBoardCoordinator_persistsAndResumesDistinctSoloAndCoopChaseSlots() {
        val storage = AppTestFixtures.tempStorageRepo("cw-gb-chase-coord")
        val lexiconRepo = LexiconPackRepository(app)
        val coordinator = GrowingBoardCoordinator(storage, lexiconRepo)
        val ruleset = englishRuleset()

        val soloOutcome = coordinator.startSession(
            mode = GrowingBoardMode.SOLO,
            baseRuleset = ruleset,
            localPlayerName = "Alice",
            playerCount = 1,
            humanCount = 1,
            aiTier = 5,
            showAllRacks = false,
            hardModeDecay = true,
            decayStyle = DecayStyle.CHASE
        )
        assertEquals("solo_chase", soloOutcome.session.slotKey)
        assertEquals(DecayStyle.CHASE, soloOutcome.session.effectiveDecayStyle)

        val coopOutcome = coordinator.startSession(
            mode = GrowingBoardMode.COOPERATIVE,
            baseRuleset = ruleset,
            localPlayerName = "Alice",
            playerCount = 2,
            humanCount = 2,
            aiTier = 5,
            showAllRacks = true,
            hardModeDecay = true,
            decayStyle = DecayStyle.CHASE
        )
        assertEquals("cooperative_chase", coopOutcome.session.slotKey)
        assertEquals(DecayStyle.CHASE, coopOutcome.session.effectiveDecayStyle)

        val mpSeats = listOf(
            PlayerSeat(0, "p1", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p2", "Bob", PlayerKind.HUMAN)
        )
        val mpOutcome = coordinator.startMultiplayerSession(
            mode = GrowingBoardMode.COMPETITIVE,
            baseRuleset = ruleset,
            seats = mpSeats,
            hardModeDecay = true,
            decayStyle = DecayStyle.CHASE
        )
        assertEquals("competitive_chase", mpOutcome.session.slotKey)
        assertEquals(DecayStyle.CHASE, mpOutcome.session.effectiveDecayStyle)

        val summaries = coordinator.listSavedSlots()
        assertTrue(summaries.any { it.slotKey == "solo_chase" && it.decayStyle == DecayStyle.CHASE })
        assertTrue(summaries.any { it.slotKey == "cooperative_chase" && it.decayStyle == DecayStyle.CHASE })

        val resumedSolo = coordinator.resumeSavedSlot("solo_chase")
        val resumedCoop = coordinator.resumeSavedSlot("cooperative_chase")
        assertNotNull(resumedSolo)
        assertNotNull(resumedCoop)
        assertEquals(DecayStyle.CHASE, resumedSolo!!.effectiveDecayStyle)
        assertEquals(DecayStyle.CHASE, resumedCoop!!.effectiveDecayStyle)
    }

    @Test
    fun homeScreen_navigatesAcrossAllFourTabsAndOmitsCenterStarGlyphs() {
        val vm = createViewModel()
        var openedGrowingBoard = false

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
                onOpenGrowingBoard = { openedGrowingBoard = true },
                onOpenFinishedMatch = {},
                onOpenLexicons = {},
                onOpenSettings = {}
            )
        }
        composeRule.waitForIdle()

        // Switch across all 4 Home tabs (Play -> Compete -> Progress -> Tools -> Play)
        val tabLabels = listOf(
            app.getString(R.string.nav_tab_compete),
            app.getString(R.string.nav_tab_progress),
            app.getString(R.string.nav_tab_tools),
            app.getString(R.string.nav_tab_play)
        )
        for (label in tabLabels) {
            composeRule.onNodeWithText(label).performClick()
            composeRule.waitForIdle()
        }

        // Legal compliance: verify key Android board/Chase/Home strings contain zero center star glyphs
        val checkedStrings = listOf(
            R.string.gb_chase_mode_badge,
            R.string.gb_chase_mode_desc,
            R.string.gb_hard_variant_chase,
            R.string.gb_hard_variant_outer,
            R.string.gb_hard_mode_title,
            R.string.gb_hard_mode_desc,
            R.string.app_name
        ).map { app.getString(it) }
        for (text in checkedStrings) {
            assertTrue("String resource must not be blank", text.isNotBlank())
            assertFalse("Center star glyph must not appear in Android UI string: $text", text.contains('★') || text.contains('✦'))
        }
        assertFalse(openedGrowingBoard)
    }
}
