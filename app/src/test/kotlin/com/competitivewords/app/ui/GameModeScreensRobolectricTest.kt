package com.competitivewords.app.ui

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.CompetitiveWordsTheme
import com.competitivewords.core.engine.ThemeModeEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GameModeScreensRobolectricTest {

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
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides app.resources) {
                content()
            }
        }
    }

    private fun settleFrames() {
        composeRule.mainClock.advanceTimeBy(250L)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        composeRule.mainClock.advanceTimeByFrame()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
    }

    @Test
    fun dailyPuzzle_duplicate_and_gridlock_screens_renderAndNavigateBack() {
        val vm = createViewModel()
        var route by mutableStateOf(0)
        var backCount = 0

        setAppContent {
            val state by vm.uiState.collectAsState()
            CompetitiveWordsTheme {
                when (route) {
                    0 -> DailyPuzzleScreen(uiState = state, viewModel = vm, onBack = { backCount++ })
                    1 -> DuplicateModeScreen(uiState = state, viewModel = vm, onBack = { backCount++ })
                    else -> GridlockScreen(uiState = state, viewModel = vm, onBack = { backCount++ })
                }
            }
        }

        val backDesc = app.getString(R.string.action_back)
        for (idx in 0..2) {
            composeRule.runOnUiThread { route = idx }
            settleFrames()
            composeRule.onNodeWithContentDescription(backDesc).performClick()
            settleFrames()
        }
        assertEquals(3, backCount)
    }

    @Test
    fun freeForAll_growingBoard_itemMode_and_specialModes_screens_renderAndNavigateBack() {
        // Verify all ThemeCategory label resources resolve cleanly
        for (cat in ThemeModeEngine.ThemeCategory.entries) {
            assertTrue(app.getString(themeCategoryLabelRes(cat)).isNotBlank())
        }

        val vm = createViewModel()
        var route by mutableStateOf(0)
        var backCount = 0

        setAppContent {
            val state by vm.uiState.collectAsState()
            CompetitiveWordsTheme {
                when (route) {
                    0 -> FreeForAllScreen(viewModel = vm, uiState = state, onBack = { backCount++ })
                    1 -> GrowingBoardScreen(viewModel = vm, uiState = state, onBack = { backCount++ })
                    2 -> ItemModeScreen(viewModel = vm, uiState = state, onBack = { backCount++ })
                    else -> SpecialModesScreen(uiState = state, viewModel = vm, onBack = { backCount++ })
                }
            }
        }

        val backDesc = app.getString(R.string.action_back)
        for (idx in 0..3) {
            composeRule.runOnUiThread { route = idx }
            settleFrames()
            composeRule.onNodeWithContentDescription(backDesc).performClick()
            settleFrames()
        }
        assertEquals(4, backCount)
    }

    @Test
    fun soloChallengesScreens_and_blankSymbolChooserDialog_renderAndSelect() {
        val vm = createViewModel()
        var route by mutableStateOf(0)
        var backCount = 0
        var chosenBlank: String? = null

        setAppContent {
            val state by vm.uiState.collectAsState()
            CompetitiveWordsTheme {
                when (route) {
                    0 -> DailyBridgeScreen(uiState = state, viewModel = vm, onBack = { backCount++ })
                    1 -> DailyBoardClearScreen(uiState = state, viewModel = vm, onBack = { backCount++ })
                    2 -> ClearBagSolitaireScreen(uiState = state, viewModel = vm, onBack = { backCount++ })
                    3 -> SpeedBlitzScreen(uiState = state, viewModel = vm, onBack = { backCount++ })
                    else -> BlankSymbolChooserDialog(
                        languageCode = "en",
                        onChoose = { chosenBlank = it },
                        onDismiss = {}
                    )
                }
            }
        }

        val backDesc = app.getString(R.string.action_back)
        for (idx in 0..3) {
            composeRule.runOnUiThread { route = idx }
            settleFrames()
            composeRule.onNodeWithContentDescription(backDesc).performClick()
            settleFrames()
        }
        assertEquals(4, backCount)

        // BlankSymbolChooserDialog picks letter "A"
        composeRule.runOnUiThread { route = 4 }
        settleFrames()
        composeRule.onNodeWithText("A").performClick()
        settleFrames()
        assertEquals("A", chosenBlank)
    }
}
