package com.competitivewords.app.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.R
import com.competitivewords.app.firebase.MultiplayerRoomDoc
import com.competitivewords.core.board.BonusLayoutGenerator
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import com.competitivewords.core.tiles.TileRatioPreset
import com.competitivewords.core.util.UhfAcousticModem
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EditorsGuideAndTransferUiRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    // -------------------------------------------------------------------------
    // 1. TileRatioControlsSection & TileRatioStudioDialog
    // -------------------------------------------------------------------------

    @Test
    fun tileRatioControlsAndStudio_toggleCustomApplyPresetsAndAdjustTileCountsAndPoints() {
        val baseDist = LanguageRegistry.ENGLISH.distribution
        var customDist by mutableStateOf<TileDistribution?>(null)
        var effectiveBagSize by mutableIntStateOf(100)
        val exactCountChosen = AtomicInteger(-1)

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        TileRatioControlsSection(
                            languageBase = baseDist,
                            customDistribution = customDist,
                            effectiveBagSize = effectiveBagSize,
                            onCustomDistributionChange = { customDist = it },
                            onUseExactCount = { count ->
                                exactCountChosen.set(count)
                                effectiveBagSize = count
                            }
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Toggle custom distribution switch ON
        composeRule.onNodeWithTag("ruleset_tile_ratios_toggle_switch").performClick()
        composeRule.waitForIdle()
        assertNotNull("Expected custom distribution after toggle ON", customDist)

        // Apply Vowel Boost preset
        composeRule.onNodeWithTag("tile_ratio_preset_${TileRatioPreset.VOWEL_BOOST.name}").performClick()
        composeRule.waitForIdle()
        val afterPreset = requireNotNull(customDist)
        val vowelsAfterPreset = afterPreset.specs.filter { it.symbol in setOf("A", "E", "I", "O", "U") }.sumOf { it.count }
        val baseVowels = baseDist.specs.filter { it.symbol in setOf("A", "E", "I", "O", "U") }.sumOf { it.count }
        assertTrue("Vowel Boost should increase vowel share", vowelsAfterPreset > baseVowels)

        // Quick +Vowels adjuster
        composeRule.onNodeWithTag("tile_ratio_quick_vowels_plus").performScrollTo().performClick()
        composeRule.waitForIdle()
        val afterPlusVowels = requireNotNull(customDist)
        assertTrue(afterPlusVowels.specs.sumOf { it.count } >= afterPreset.specs.sumOf { it.count })

        // Sync bag size to exact custom count so scaled hint collapses cleanly
        composeRule.onNodeWithTag("tile_ratio_use_exact_count_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(afterPlusVowels.specs.sumOf { it.count }, exactCountChosen.get())

        // Open full-screen Tile Ratio Studio dialog
        composeRule.onNodeWithTag("ruleset_open_tile_ratio_studio").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tile_ratio_studio_dialog").assertIsDisplayed()

        // Filter to Vowels so A is immediately first row in LazyColumn
        composeRule.onNodeWithText(context.getString(R.string.ruleset_tile_ratios_filter_vowels)).performClick()
        composeRule.waitForIdle()

        // Toggle Edit Points and increment tile A points before changing count (keeps summary compact)
        composeRule.onNodeWithTag("tile_ratio_edit_points_chip").performClick()
        composeRule.waitForIdle()
        val aPtsBefore = requireNotNull(customDist).specs.first { it.symbol == "A" }.points
        composeRule.onNodeWithTag("tile_ratio_pts_inc_A").performClick()
        composeRule.waitForIdle()
        assertEquals(aPtsBefore + 1, requireNotNull(customDist).specs.first { it.symbol == "A" }.points)

        // Increment tile A count
        val aCountBefore = requireNotNull(customDist).specs.first { it.symbol == "A" }.count
        composeRule.onNodeWithTag("tile_ratio_inc_A").performClick()
        composeRule.waitForIdle()
        assertEquals(aCountBefore + 1, requireNotNull(customDist).specs.first { it.symbol == "A" }.count)

        // Reset to language default inside studio
        composeRule.onNodeWithTag("tile_ratio_studio_reset_btn").performClick()
        composeRule.waitForIdle()
        assertNull("Reset must clear customDistribution back to null", customDist)

        // Close studio
        composeRule.onNodeWithTag("tile_ratio_studio_done_btn").performClick()
        composeRule.waitForIdle()
    }

    // -------------------------------------------------------------------------
    // 2. BonusLayoutControlsSection (Generator, Bake, Transforms, Undo/Redo)
    // -------------------------------------------------------------------------

    @Test
    fun bonusLayoutControlsSection_switchesKindsBakesCustomAppliesTransformsAndUndoes() {
        var width by mutableIntStateOf(9)
        var height by mutableIntStateOf(9)
        var bonusKind by mutableStateOf(BonusLayoutKind.SCALED_CLASSIC)
        var geoPattern by mutableStateOf(GeometricPattern.RINGS)
        var density by mutableStateOf(BonusDensityConfig())
        var seed by mutableLongStateOf(42L)
        var customOverrides by mutableStateOf<Map<Coord, BonusSquareType>>(emptyMap())

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    val spec = BonusLayoutSpec(
                        kind = bonusKind,
                        geometricPattern = geoPattern,
                        density = density,
                        seed = seed,
                        customOverrides = customOverrides
                    )
                    val previewBonuses = BonusLayoutGenerator.generate(width, height, spec)
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        BonusLayoutControlsSection(
                            boardName = "Studio Test",
                            width = width,
                            height = height,
                            bonusKind = bonusKind,
                            geoPattern = geoPattern,
                            density = density,
                            seed = seed,
                            customOverrides = customOverrides,
                            previewBonuses = previewBonuses,
                            onWidthHeightChange = { w, h -> width = w; height = h },
                            onBonusKindChange = { bonusKind = it },
                            onGeoPatternChange = { geoPattern = it },
                            onDensityChange = { density = it },
                            onSeedChange = { seed = it },
                            onCustomOverridesChange = { customOverrides = it }
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Switch to SYMMETRIC_RANDOM and re-roll seed
        composeRule.onNodeWithTag("bonus_kind_symmetric_random").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(BonusLayoutKind.SYMMETRIC_RANDOM, bonusKind)
        val oldSeed = seed
        composeRule.onNodeWithTag("bonus_seed_reroll_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(seed in 1L..999_999L)

        // Click "Customize Manually" to bake layout into CUSTOM mode
        composeRule.onNodeWithTag("bonus_customize_manually_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(BonusLayoutKind.CUSTOM, bonusKind)
        assertTrue("Baked custom overrides should not be empty", customOverrides.isNotEmpty())

        // Select TRIPLE_WORD brush and paint corners
        composeRule.onNodeWithTag("bonus_brush_triple_word").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bonus_tool_corners").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(BonusSquareType.TRIPLE_WORD, customOverrides[Coord(0, 0)])
        assertEquals(BonusSquareType.TRIPLE_WORD, customOverrides[Coord(8, 8)])

        // Clear + undo/redo round-trip
        val beforeClear = customOverrides
        composeRule.onNodeWithTag("bonus_tool_clear").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue("Clear should leave only start-zone squares", customOverrides.size <= 4)

        composeRule.onNodeWithTag("bonus_undo_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(beforeClear, customOverrides)

        composeRule.onNodeWithTag("bonus_redo_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(customOverrides.size <= 4)
        assertNotEquals(0L, oldSeed)
    }

    // -------------------------------------------------------------------------
    // 3. MultiplayerImplicationsDialog
    // -------------------------------------------------------------------------

    @Test
    fun multiplayerImplicationsDialog_filtersHighlightsTogglesAllAndCloses() {
        val dismissed = AtomicBoolean(false)
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    MultiplayerImplicationsDialog(
                        highlightMode = ConnectionMode.FIREBASE_CLOUD,
                        onDismiss = { dismissed.set(true) }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mp_implications_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("mp_guide_card_firebase_cloud").assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.mp_guide_current_badge)).assertIsDisplayed()

        // Filter to Online (Firebase + Relay); collapse Firebase card first so Relay card is above the fold
        composeRule.onNodeWithTag("mp_guide_filter_online").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mp_guide_card_firebase_cloud").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mp_guide_card_internet_relay").assertIsDisplayed()

        // Expand all -> Collapse all
        composeRule.onNodeWithTag("mp_implications_toggle_all_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mp_implications_toggle_all_btn").performClick()
        composeRule.waitForIdle()

        // Filter to Transfers (UHF, QR, NFC, SMS)
        composeRule.onNodeWithTag("mp_guide_filter_transfers").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mp_guide_card_uhf_audio").assertIsDisplayed()

        composeRule.onNodeWithTag("mp_implications_close_btn").performClick()
        composeRule.waitForIdle()
        assertTrue(dismissed.get())
    }

    // -------------------------------------------------------------------------
    // 4. ResumeFromTransferDialog, NfcJoinAndHandoffDialog, UhfMatchTransceiverBar & MatchSyncStatusPill
    // -------------------------------------------------------------------------

    @Test
    fun resumeFromTransferDialog_firesAllFourTransferOptions() {
        val picked = AtomicReference<String?>(null)
        val dismissedCount = AtomicInteger(0)
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    ResumeFromTransferDialog(
                        onPickNfc = { picked.set("nfc") },
                        onPickAudio = { picked.set("audio") },
                        onPickQr = { picked.set("qr") },
                        onPickMessageCode = { picked.set("msg") },
                        onDismiss = { dismissedCount.incrementAndGet() }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("resume_via_nfc_btn").performClick()
        composeRule.waitForIdle()
        assertEquals("nfc", picked.get())

        composeRule.onNodeWithTag("resume_via_audio_btn").performClick()
        composeRule.waitForIdle()
        assertEquals("audio", picked.get())

        composeRule.onNodeWithTag("resume_via_qr_btn").performClick()
        composeRule.waitForIdle()
        assertEquals("qr", picked.get())

        composeRule.onNodeWithTag("resume_via_msg_btn").performClick()
        composeRule.waitForIdle()
        assertEquals("msg", picked.get())
        assertEquals(4, dismissedCount.get())
    }

    @Test
    fun nfcJoinAndHandoffDialog_rendersAndClosesCleanly() {
        val nfcDismissed = AtomicBoolean(false)
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    NfcJoinAndHandoffDialog(
                        title = "NFC Handoff",
                        outboundPayloadText = "CWJ2:test",
                        outboundDeepLinkUri = "competitivewords://join?d=test",
                        onPayloadReceived = { true },
                        onDismiss = { nfcDismissed.set(true) }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nfc_dialog_close_btn").performClick()
        composeRule.waitForIdle()
        assertTrue(nfcDismissed.get())
    }

    @Test
    fun uhfMatchTransceiverBarAndMatchSyncStatusPill_renderAndFireActions() {
        val bandToggled = AtomicBoolean(false)
        val nfcOpened = AtomicBoolean(false)
        val qrOpened = AtomicBoolean(false)
        val switchClicked = AtomicBoolean(false)
        val uiState = AppUiState(
            profile = PlayerProfile(
                displayName = "Alice",
                avatarColorHex = 0xFF336699L,
                publicKeyHex = "pk",
                privateKeyHex = "sk"
            ),
            savedRulesets = emptyList(),
            activeRuleset = Ruleset.classic(),
            installedLexicons = emptyList(),
            connectionMode = ConnectionMode.FIREBASE_CLOUD,
            activeFirebaseRoom = MultiplayerRoomDoc(id = "r1", roomCode = "WXYZ99")
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    Column {
                        MatchSyncStatusPill(
                            uiState = uiState,
                            isDisconnected = true,
                            onChangeSyncClick = { switchClicked.set(true) }
                        )
                        UhfMatchTransceiverBar(
                            activePlayerName = "Alice",
                            selectedBand = UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC,
                            onToggleBand = { bandToggled.set(true) },
                            onExportTurnBytes = { byteArrayOf(1, 2, 3) },
                            onImportTurnBytes = { true },
                            onOpenNfcHandoff = { nfcOpened.set(true) },
                            onOpenQrTurn = { qrOpened.set(true) }
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("match_sync_status_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("match_sync_status_switch_btn").performClick()
        composeRule.onNodeWithTag("match_uhf_transceiver_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("match_uhf_band_toggle_btn").performClick()
        composeRule.onNodeWithTag("match_uhf_nfc_btn").performClick()
        composeRule.onNodeWithTag("match_uhf_qr_btn").performClick()
        composeRule.waitForIdle()

        assertTrue(switchClicked.get())
        assertTrue(bandToggled.get())
        assertTrue(nfcOpened.get())
        assertTrue(qrOpened.get())
    }
}
