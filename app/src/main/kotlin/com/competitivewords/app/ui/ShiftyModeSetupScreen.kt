package com.competitivewords.app.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.core.engine.ShiftyBoardEngine

/**
 * Full-screen Shifty Mode setup page sharing the unified ModeSetupComponents kit
 * with Growing Board, Free-for-All, Item Mode, and all In-Development Modes.
 */
@Composable
fun ShiftyModeSetupScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onBack: () -> Unit,
    onStartShiftyMatch: (
        intervalTurns: Int,
        boardSize: Int,
        mode: Int,
        aiTier: Int,
        lineShiftsEnabled: Boolean,
        ringRotationEnabled: Boolean,
        ringCenterOnly: Boolean
    ) -> Unit,
    onOpenShiftyLobby: (
        intervalTurns: Int,
        boardSize: Int,
        lineShiftsEnabled: Boolean,
        ringRotationEnabled: Boolean,
        ringCenterOnly: Boolean
    ) -> Unit
) {
    var multiplayerTab by rememberSaveable { mutableStateOf(false) }
    var selectedInterval by rememberSaveable { mutableIntStateOf(ShiftyBoardEngine.DEFAULT_INTERVAL_TURNS) }
    var selectedBoardSize by rememberSaveable { mutableIntStateOf(11) }
    var selectedLocalMode by rememberSaveable { mutableIntStateOf(0) } // 0 = vs Computer, 1 = Pass & Play (2P), 2 = Solo
    var selectedAiTier by rememberSaveable { mutableIntStateOf(uiState.quickPlaySettings.aiTier) }
    var lineShiftsEnabled by rememberSaveable { mutableStateOf(true) }
    var ringRotationEnabled by rememberSaveable { mutableStateOf(false) }
    var ringCenterOnly by rememberSaveable { mutableStateOf(false) }
    var pendingCapacityAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val effectivePlayerCount = if (!multiplayerTab && selectedLocalMode == 2) 1 else 2
    val isBalancedOrder = ShiftyBoardEngine.isTurnOrderBalanced(selectedInterval, effectivePlayerCount)

    fun launchWithCapacityCheck(action: () -> Unit) {
        if (viewModel.isAtSavedMatchCapacity()) {
            pendingCapacityAction = action
        } else {
            action()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            AppScreenTopBar(
                title = tr(R.string.shifty_setup_title),
                onBack = onBack,
                backTestTag = "shifty_setup_back_btn"
            )
        }
    ) { padding ->
        ModeSetupScrollContainer(modifier = Modifier.padding(padding)) {
            ModeSetupHeroCard(
                icon = AppIcons.SwapHoriz,
                title = tr(R.string.shifty_setup_title),
                subtitle = tr(R.string.shifty_setup_desc),
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                onContainerColor = MaterialTheme.colorScheme.onSecondaryContainer,
                badgeColor = MaterialTheme.colorScheme.secondary,
                badgeContentColor = MaterialTheme.colorScheme.onSecondary
            )

            ModeSetupLocalMultiplayerTabs(
                isMultiplayer = multiplayerTab,
                onSelectMultiplayer = { multiplayerTab = it },
                localTestTag = "shifty_tab_local",
                multiplayerTestTag = "shifty_tab_multiplayer",
                rowTestTag = "shifty_play_mode_tabs"
            )

            // Shift Frequency Card
            ModeSetupSectionCard(title = tr(R.string.shifty_setup_interval_label)) {
                ModeSetupChipRow(
                    options = ShiftyBoardEngine.SUPPORTED_INTERVALS.map { interval ->
                        ModeSetupChipOption(
                            value = interval,
                            label = tr(R.string.shifty_interval_chip, interval),
                            testTag = "shifty_setup_interval_$interval"
                        )
                    },
                    selected = selectedInterval,
                    onSelect = { selectedInterval = it },
                    equalWidth = false
                )
                if (!isBalancedOrder) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = tr(R.string.shifty_balance_tip),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }

            // Shift Types Card
            ModeSetupSectionCard {
                ShiftyShiftOptionsPanel(
                    lineShiftsEnabled = lineShiftsEnabled,
                    ringRotationEnabled = ringRotationEnabled,
                    ringCenterOnly = ringCenterOnly,
                    tagPrefix = "shifty_setup",
                    onChange = { lines, rings, centerOnly ->
                        lineShiftsEnabled = lines
                        ringRotationEnabled = rings
                        ringCenterOnly = centerOnly
                    }
                )
            }

            // Board Size Card
            ModeSetupBoardSizeCard(
                title = tr(R.string.shifty_setup_board_label),
                selectedBoardSize = selectedBoardSize,
                onSelectBoardSize = { selectedBoardSize = it },
                tagForSize = { "shifty_setup_size_$it" }
            )

            if (multiplayerTab) {
                ModeMultiplayerLobbyCard(
                    buttonTestTag = "shifty_setup_multiplayer_lobby_btn",
                    onOpenLobby = {
                        onOpenShiftyLobby(
                            selectedInterval,
                            selectedBoardSize,
                            lineShiftsEnabled,
                            ringRotationEnabled,
                            ringCenterOnly
                        )
                    }
                )
            } else {
                // Local Opponent & AI Difficulty Card
                ModeSetupSectionCard(title = tr(R.string.shifty_setup_mode_label)) {
                    ModeSetupChipRow(
                        options = listOf(
                            ModeSetupChipOption(0, tr(R.string.shifty_mode_vs_ai, selectedAiTier), "shifty_setup_mode_ai"),
                            ModeSetupChipOption(1, tr(R.string.shifty_mode_pass_play), "shifty_setup_mode_pnp"),
                            ModeSetupChipOption(2, tr(R.string.shifty_mode_solo), "shifty_setup_mode_solo")
                        ),
                        selected = selectedLocalMode,
                        onSelect = { selectedLocalMode = it },
                        equalWidth = false
                    )

                    if (selectedLocalMode == 0) {
                        ModeSetupAiDifficultyControl(
                            aiTier = selectedAiTier,
                            onSelectAiTier = { selectedAiTier = it }
                        )
                    }
                }

                ModeSetupPrimaryActionButton(
                    text = tr(R.string.shifty_start_btn),
                    testTag = "shifty_setup_start_btn",
                    onClick = {
                        launchWithCapacityCheck {
                            onStartShiftyMatch(
                                selectedInterval,
                                selectedBoardSize,
                                selectedLocalMode,
                                selectedAiTier,
                                lineShiftsEnabled,
                                ringRotationEnabled,
                                ringCenterOnly
                            )
                        }
                    }
                )
            }
        }
    }

    pendingCapacityAction?.let { proceedAction ->
        SavedGamesFullDialog(
            savedMatches = uiState.savedMatches,
            localPlayerId = uiState.profile.publicKeyHex,
            onEvictAndContinue = { evictMatchId ->
                viewModel.abandonSavedMatch(evictMatchId)
                pendingCapacityAction = null
                proceedAction()
            },
            onDismiss = { pendingCapacityAction = null }
        )
    }
}
