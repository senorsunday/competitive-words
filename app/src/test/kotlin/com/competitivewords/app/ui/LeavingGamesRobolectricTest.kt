package com.competitivewords.app.ui

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.CompetitiveWordsTheme
import com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind
import com.competitivewords.core.model.Coord
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Back in the middle of a game keeps the game, and says so first where it can't. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LeavingGamesRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun newViewModel() = AppViewModel(app)

    private val AppViewModel.state get() = uiState.value

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 60_000
        while (!condition()) {
            assertTrue("Timed out waiting for $what", System.currentTimeMillis() < deadline)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
    }

    private fun AppViewModel.editState(change: (AppUiState) -> AppUiState) {
        val field = AppViewModel::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(this) as MutableStateFlow<AppUiState>
        flow.value = change(flow.value)
    }

    private fun setAppContent(content: @Composable () -> Unit) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides app.resources) {
                CompetitiveWordsTheme { content() }
            }
        }
        settleFrames()
    }

    private fun settleFrames() {
        composeRule.mainClock.advanceTimeBy(250L)
        shadowOf(Looper.getMainLooper()).idle()
        composeRule.mainClock.advanceTimeByFrame()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun pressBackArrow() {
        composeRule.onNodeWithContentDescription(app.getString(R.string.action_back)).performClick()
        settleFrames()
    }

    private fun AppViewModel.startItemGame() {
        startItemModeSession()
        waitFor("the Item Mode game") { state.itemModeSession != null && !state.itemModeBusy }
    }

    @Test
    fun backKeepsAnItemModeGameForHome() {
        val vm = newViewModel()
        vm.startItemGame()
        val played = vm.state.itemModeSession!!
        var wentHome = 0
        setAppContent {
            val state by vm.uiState.collectAsState()
            ItemModeScreen(viewModel = vm, uiState = state, onBack = {}, onExitToHome = { wentHome++ })
        }

        pressBackArrow()
        assertEquals(1, wentHome)
        assertNull("A game nobody is looking at is no longer the open one", vm.state.itemModeSession)
        assertEquals(listOf(played.sessionId), vm.state.setAsideGames.map { it.sessionId })

        assertTrue(vm.resumeSetAsideGame(played.sessionId))
        assertEquals(played, vm.state.itemModeSession)
        assertTrue(vm.state.setAsideGames.isEmpty())
    }

    @Test
    fun aLiveGameAsksBeforeBackLeavesIt() {
        val vm = newViewModel()
        vm.startItemGame()
        vm.editState { it.copy(itemModeConnectionMode = ConnectionMode.LAN_WIFI) }
        val live = vm.state.itemModeSession!!
        var wentHome = 0
        setAppContent {
            val state by vm.uiState.collectAsState()
            ItemModeScreen(viewModel = vm, uiState = state, onBack = {}, onExitToHome = { wentHome++ })
        }

        pressBackArrow()
        composeRule.onNodeWithTag("live_leave_stay_btn").performClick()
        settleFrames()
        assertEquals(live.sessionId, vm.state.itemModeSession?.sessionId)
        assertEquals(0, wentHome)

        pressBackArrow()
        composeRule.onNodeWithTag("live_leave_confirm_btn").performClick()
        settleFrames()
        assertEquals(1, wentHome)
        assertNull(vm.state.itemModeSession)
        assertTrue("A live game can't wait for this player", vm.state.setAsideGames.isEmpty())
    }

    @Test
    fun severalLeftGamesWaitSideBySide() {
        val vm = newViewModel()
        vm.startItemGame()
        val first = vm.state.itemModeSession!!.sessionId
        vm.leaveItemModeGame()
        vm.startItemGame()
        val second = vm.state.itemModeSession!!.sessionId
        assertNotEquals(first, second)

        assertTrue(vm.resumeSetAsideGame(first))
        assertEquals(first, vm.state.itemModeSession?.sessionId)
        assertEquals("The open game makes room for the one picked", listOf(second), vm.state.setAsideGames.map { it.sessionId })
        assertFalse(vm.resumeSetAsideGame("no-such-game"))
    }

    @Test
    fun aLeftFreeForAllComesBackPaused() {
        val vm = newViewModel()
        vm.startFreeForAllSession(botCount = 1)
        waitFor("the Free-for-All") { vm.state.freeForAllSession != null && !vm.state.freeForAllBusy }
        val id = vm.state.freeForAllSession!!.sessionId
        vm.leaveFreeForAllGame()
        assertNull(vm.state.freeForAllSession)

        assertTrue(vm.resumeSetAsideGame(id))
        assertEquals(id, vm.state.freeForAllSession?.sessionId)
        assertTrue("The bots wait until the player is ready", vm.state.freeForAllPaused)
    }

    @Test
    fun aLeftInDevelopmentGameStaysPlayableAfterAnotherMode() {
        val vm = newViewModel()
        fun start(kind: SpecialModeKind): String {
            vm.openSpecialModeSetup(kind)
            vm.startSpecialMode(kind)
            waitFor("$kind") { vm.state.specialModeSession?.modeKind == kind && !vm.state.specialModeBusy }
            return vm.state.specialModeSession!!.sessionId
        }
        val territory = start(SpecialModeKind.TERRITORY)
        vm.leaveSpecialModeGame()
        start(SpecialModeKind.THEME_MODE)
        vm.leaveSpecialModeGame()

        assertTrue(vm.resumeSetAsideGame(territory))
        assertEquals(SpecialModeKind.TERRITORY, vm.state.specialModeSession?.modeKind)
        assertEquals(SpecialModeKind.TERRITORY, vm.state.selectedSpecialModeSetupKind)
        vm.restartSpecialMode()
        waitFor("the restart") { vm.state.specialModeSession?.sessionId != territory }
        assertEquals("Restart uses the resumed game's own setup", SpecialModeKind.TERRITORY, vm.state.specialModeSession?.modeKind)
    }

    @Test
    fun soloModesReopenTheUnfinishedGame() {
        val vm = newViewModel()
        vm.openDuplicate(6)
        val untouched = vm.state.duplicateSession!!.sessionId
        vm.openDuplicate(6)
        assertNotEquals("Nothing was played, so a new match is fine", untouched, vm.state.duplicateSession!!.sessionId)
        val duplicate = vm.state.duplicateSession!!
        val tile = duplicate.sharedRack.first { !it.isBlank }
        vm.placeDuplicateDraft(Coord(7, 7), tile, null)
        vm.openDuplicate(6)
        assertEquals(duplicate.sessionId, vm.state.duplicateSession!!.sessionId)

        vm.openClearBagSolitaire()
        waitFor("the bag") { vm.state.clearBagSession != null }
        vm.editState { it.copy(clearBagSession = it.clearBagSession!!.copy(turnsTaken = 3)) }
        val bag = vm.state.clearBagSession
        vm.openClearBagSolitaire()

        vm.openSpeedBlitz()
        waitFor("the round") { vm.state.speedBlitzSession != null }
        vm.editState { it.copy(speedBlitzSession = it.speedBlitzSession!!.copy(wordsPlayed = listOf("CAT"))) }
        val round = vm.state.speedBlitzSession!!
        vm.openSpeedBlitz()
        assertEquals("The clock waits for the player", round.copy(isPaused = true), vm.state.speedBlitzSession)
        assertEquals(bag, vm.state.clearBagSession)
    }

    @Test
    fun aFinishedGameMakesWayForSetup() {
        val vm = newViewModel()
        vm.startItemGame()
        vm.clearFinishedItemModeGame()
        assertTrue("An unfinished game stays", vm.state.itemModeSession != null)
        vm.editState { it.copy(itemModeSession = it.itemModeSession!!.copy(isFinished = true)) }
        vm.clearFinishedItemModeGame()
        assertNull(vm.state.itemModeSession)
    }

    @Test
    fun theRulesEditorAsksOnlyWhenThereAreChangesToLose() {
        val vm = newViewModel()
        var backs = 0
        setAppContent {
            val state by vm.uiState.collectAsState()
            RulesetEditorScreen(uiState = state, viewModel = vm, onBack = { backs++ }, onProceedToLobby = {})
        }
        pressBackArrow()
        assertEquals(1, backs)
        composeRule.onAllNodesWithTag("ruleset_discard_btn").assertCountEquals(0)

        composeRule.onNodeWithTag("ruleset_read_left_chip").performSemanticsAction(SemanticsActions.OnClick)
        settleFrames()
        pressBackArrow()
        assertEquals("The change is still there to save", 1, backs)
        composeRule.onNodeWithTag("ruleset_discard_btn").performClick()
        settleFrames()
        assertEquals(2, backs)
    }

    @Test
    fun cancellingTheBlankPickerKeepsTheOtherTiles() {
        val vm = newViewModel()
        vm.startQuickMatchVsAi(3)
        val rack = vm.state.activeMatch!!.racks[0]!!
        val draft = DraftPlacement(Coord(7, 7), rack[0])
        vm.editState { it.copy(draftPlacements = listOf(draft), pendingBlankCoord = Coord(8, 7) to rack[1]) }
        vm.cancelPendingBlank()
        assertNull(vm.state.pendingBlankCoord)
        assertEquals(listOf(draft), vm.state.draftPlacements)
    }
}
