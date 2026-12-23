package com.competitivewords.app.ui

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.data.WasmBundleStatus
import com.competitivewords.app.network.NetworkSettings
import com.competitivewords.app.network.StaticHttpAsset
import com.competitivewords.app.network.WebActionResult
import com.competitivewords.app.network.WebHostBridge
import com.competitivewords.app.network.WebJoinResult
import com.competitivewords.app.network.WebLobbySnapshot
import com.competitivewords.app.ui.theme.CompetitiveWordsTheme
import com.competitivewords.core.ai.AiCommentaryMessage
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.PlayedTileInspection
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.TilePlacementInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WasmHostUiRobolectricTest {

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
        authenticatedDisplayName = "Tester",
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

    private fun stubBridge(): WebHostBridge = object : WebHostBridge {
        override fun currentStateVersion(): Long = 1L
        override fun currentLobbySnapshot(): WebLobbySnapshot = WebLobbySnapshot(
            hostDisplayName = "Host",
            rulesetName = "Standard 15×15",
            boardWidth = 15,
            boardHeight = 15,
            topologyLabel = "Flat",
            seats = emptyList()
        )
        override fun currentMatchState(): MatchState? = null
        override fun currentAiCommentary(): AiCommentaryMessage? = null
        override fun joinBrowserPlayer(displayName: String, existingToken: String?): WebJoinResult =
            WebJoinResult(ok = false, error = "Closed")
        override fun resolveSeatForToken(token: String): Pair<Int, String>? = null
        override fun previewBrowserPlay(
            token: String,
            placements: List<TilePlacementInput>,
            chosenLoopStarts: Map<String, Int>
        ): MatchEngine.MovePreviewResult = MatchEngine.MovePreviewResult.Invalid("N/A")
        override fun submitBrowserPlay(
            token: String,
            placements: List<TilePlacementInput>,
            chosenLoopStarts: Map<String, Int>
        ): WebActionResult = WebActionResult(false, "N/A")
        override fun submitBrowserSwap(token: String, tileIds: List<Int>): WebActionResult = WebActionResult(false, "N/A")
        override fun submitBrowserPass(token: String): WebActionResult = WebActionResult(false, "N/A")
        override fun submitBrowserOverride(token: String, word: String, isBan: Boolean): WebActionResult = WebActionResult(false, "N/A")
        override fun inspectPlayedTile(coord: Coord): PlayedTileInspection? = null
    }

    @Test
    fun settingsScreen_wasmToggleOffHidesActions_andClickingEnablesSetting() {
        val vm = createViewModel()
        vm.setServeWasmWebApp(false)

        setAppContent {
            val state by vm.uiState.collectAsState()
            ProfileAndSettingsScreen(
                initialCategory = SettingsCategory.MULTIPLAYER,
                uiState = state,
                viewModel = vm,
                onOpenLexicons = {},
                onBack = {}
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_wasm_host_switch")
            .performScrollTo()
            .assertIsOff()
        composeRule.onNodeWithTag("settings_wasm_download_btn").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_wasm_delete_btn").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_wasm_start_server_btn").assertDoesNotExist()

        // Toggle switch ON -> updates ViewModel state, reveals Download button, and starts auto-download when uninstalled
        composeRule.onNodeWithTag("settings_wasm_host_switch").performClick()
        composeRule.waitForIdle()

        assertTrue(vm.uiState.value.networkSettings.serveWasmWebApp)
        composeRule.onNodeWithTag("settings_wasm_host_switch").assertIsOn()
        composeRule.onNodeWithTag("settings_wasm_download_btn")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("settings_wasm_start_server_btn").assertDoesNotExist()
    }

    @Test
    fun settingsScreen_wasmEnabledDownloadingAndErrorStatesRenderFeedback() {
        val vm = createViewModel()
        val state = vm.uiState.value.copy(
            networkSettings = NetworkSettings(serveWasmWebApp = true),
            wasmBundleStatus = WasmBundleStatus(isInstalled = false),
            wasmBundleDownloading = true,
            wasmBundleProgressText = "Downloading core.wasm (2/6)",
            wasmBundleError = "Connection timed out"
        )

        setAppContent {
            ProfileAndSettingsScreen(
                initialCategory = SettingsCategory.MULTIPLAYER,
                uiState = state,
                viewModel = vm,
                onOpenLexicons = {},
                onBack = {}
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_wasm_download_btn")
            .performScrollTo()
            .assertIsNotEnabled()
        composeRule.onNodeWithText("Downloading core.wasm (2/6)").assertExists()
        composeRule.onNodeWithText("Connection timed out").assertExists()
    }

    @Test
    fun settingsScreen_wasmInstalledShowsUpdateDeleteStart_andRunningShowsLiveControls() {
        val vm = createViewModel()
        val installedStatus = WasmBundleStatus(
            isInstalled = true,
            fileCount = 6,
            totalBytes = 1_572_864L
        )

        // 1. Installed, server stopped
        val installedStopped = vm.uiState.value.copy(
            networkSettings = NetworkSettings(serveWasmWebApp = true),
            wasmBundleStatus = installedStatus,
            wasmStandaloneHostRunning = false
        )
        setAppContent {
            ProfileAndSettingsScreen(
                initialCategory = SettingsCategory.MULTIPLAYER,
                uiState = installedStopped,
                viewModel = vm,
                onOpenLexicons = {},
                onBack = {}
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_wasm_download_btn")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
        composeRule.onNodeWithTag("settings_wasm_delete_btn")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
        composeRule.onNodeWithTag("settings_wasm_start_server_btn")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
        composeRule.onNodeWithTag("settings_wasm_stop_server_btn").assertDoesNotExist()
    }

    @Test
    fun settingsScreen_wasmStandaloneRunningShowsUrlsCopyShareAndStop() {
        val vm = createViewModel()
        val runningState = vm.uiState.value.copy(
            networkSettings = NetworkSettings(serveWasmWebApp = true),
            wasmBundleStatus = WasmBundleStatus(
                isInstalled = true,
                fileCount = 6,
                totalBytes = 1_572_864L
            ),
            wasmStandaloneHostRunning = true,
            wasmHostUrls = listOf("https://192.168.1.42:8080"),
            wasmHostCertFingerprint = "AA:BB:CC:DD"
        )

        setAppContent {
            ProfileAndSettingsScreen(
                initialCategory = SettingsCategory.MULTIPLAYER,
                uiState = runningState,
                viewModel = vm,
                onOpenLexicons = {},
                onBack = {}
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("https://192.168.1.42:8080")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("settings_wasm_copy_url_btn")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("settings_wasm_share_url_btn")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("settings_wasm_stop_server_btn")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("settings_wasm_start_server_btn").assertDoesNotExist()
    }

    @Test
    fun lobbyScreen_showsWasmAppNoticeOnItsOwnOriginWhenEnabledAndInstalled() {
        val vm = createViewModel()
        val stateWithWasm = vm.uiState.value.copy(
            connectionMode = ConnectionMode.LOCAL_WEB_HOST,
            webHostRunning = true,
            webHostUrls = listOf("https://192.168.1.42:8080"),
            webHostWasmAppUrls = listOf("https://192.168.1.42:8180"),
            networkSettings = NetworkSettings(serveWasmWebApp = true),
            wasmBundleStatus = WasmBundleStatus(isInstalled = true, fileCount = 6, totalBytes = 1_500_000L)
        )

        setAppContent {
            LobbyScreen(
                uiState = stateWithWasm,
                viewModel = vm,
                onBack = {},
                onMatchStarted = {}
            )
        }
        composeRule.waitForIdle()

        // The downloaded app is offered on its own port, never under the match server's origin.
        composeRule.onNodeWithText("https://192.168.1.42:8180", substring = true)
            .assertExists()
        composeRule.onNodeWithText("/wasm/", substring = true)
            .assertDoesNotExist()
    }

    @Test
    fun lobbyScreen_hidesWasmSubpathNoticeWhenSettingDisabled() {
        val vm = createViewModel()
        val stateWithoutWasm = vm.uiState.value.copy(
            connectionMode = ConnectionMode.LOCAL_WEB_HOST,
            webHostRunning = true,
            webHostUrls = listOf("https://192.168.1.42:8080"),
            webHostWasmAppUrls = listOf("https://192.168.1.42:8180"),
            networkSettings = NetworkSettings(serveWasmWebApp = false),
            wasmBundleStatus = WasmBundleStatus(isInstalled = true, fileCount = 6, totalBytes = 1_500_000L)
        )

        setAppContent {
            LobbyScreen(
                uiState = stateWithoutWasm,
                viewModel = vm,
                onBack = {},
                onMatchStarted = {}
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("/wasm/", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("https://192.168.1.42:8180", substring = true).assertDoesNotExist()
    }

    @Test
    fun appViewModel_wasmToggleAndDeleteBundleUpdateStateCleanly() {
        val vm = createViewModel()
        vm.setServeWasmWebApp(true)
        assertTrue(vm.uiState.value.networkSettings.serveWasmWebApp)

        vm.deleteWasmBundle()
        assertFalse(vm.uiState.value.wasmBundleStatus.isInstalled)
        assertFalse(vm.uiState.value.wasmStandaloneHostRunning)

        vm.setServeWasmWebApp(false)
        assertFalse(vm.uiState.value.networkSettings.serveWasmWebApp)
        assertFalse(vm.uiState.value.wasmStandaloneHostRunning)
    }

    @Test
    fun webHostLifecycleCoordinator_switchesCleanlyBetweenMatchModeAndStandaloneWasmMode() {
        val coordinator = WebHostLifecycleCoordinator(app)
        val wasmStaticIndex = "<!doctype html><html>COORDINATOR_WASM_ROOT</html>".toByteArray(StandardCharsets.UTF_8)
        val staticProvider: (String) -> StaticHttpAsset? = { path ->
            if (path == "index.html") StaticHttpAsset(contentType = "text/html; charset=utf-8", body = wasmStaticIndex) else null
        }

        try {
            // 1. Start in co-hosted match mode (serveStaticAtRoot = false)
            val matchLatch = CountDownLatch(1)
            val matchAlreadyRunning = AtomicBoolean(true)
            val matchUrls = AtomicReference<List<String>>(emptyList())
            val matchError = AtomicReference<String?>(null)
            coordinator.start(
                bridge = stubBridge(),
                onStopRequested = {},
                onLive = { urls, already ->
                    matchUrls.set(urls)
                    matchAlreadyRunning.set(already)
                    matchLatch.countDown()
                },
                onError = { err ->
                    matchError.set(err)
                    matchLatch.countDown()
                },
                staticAssetProvider = staticProvider,
                serveStaticAtRoot = false
            )
            assertTrue("Match mode server failed to start: ${matchError.get()}", matchLatch.await(8, TimeUnit.SECONDS))
            assertEquals(null, matchError.get())
            assertFalse(matchAlreadyRunning.get())
            assertTrue(matchUrls.get().isNotEmpty())

            // 2. Calling start again with SAME mode reuses running server (alreadyRunning == true)
            val reuseLatch = CountDownLatch(1)
            val reusedFlag = AtomicBoolean(false)
            coordinator.start(
                bridge = stubBridge(),
                onStopRequested = {},
                onLive = { _, already ->
                    reusedFlag.set(already)
                    reuseLatch.countDown()
                },
                onError = { reuseLatch.countDown() },
                staticAssetProvider = staticProvider,
                serveStaticAtRoot = false
            )
            assertTrue(reuseLatch.await(5, TimeUnit.SECONDS))
            assertTrue("Calling start in same mode should reuse running server", reusedFlag.get())

            // 3. Switching to standalone WASM mode (serveStaticAtRoot = true) MUST restart server (alreadyRunning == false)
            val wasmLatch = CountDownLatch(1)
            val wasmAlreadyRunning = AtomicBoolean(true)
            val wasmError = AtomicReference<String?>(null)
            coordinator.start(
                bridge = stubBridge(),
                onStopRequested = {},
                onLive = { _, already ->
                    wasmAlreadyRunning.set(already)
                    wasmLatch.countDown()
                },
                onError = { err ->
                    wasmError.set(err)
                    wasmLatch.countDown()
                },
                staticAssetProvider = staticProvider,
                serveStaticAtRoot = true
            )
            assertTrue("Standalone WASM mode switch failed: ${wasmError.get()}", wasmLatch.await(8, TimeUnit.SECONDS))
            assertEquals(null, wasmError.get())
            assertFalse("Switching serveStaticAtRoot mode must restart server", wasmAlreadyRunning.get())
        } finally {
            coordinator.stop()
        }
    }
}
