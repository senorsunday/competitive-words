package com.competitivewords.app.ui

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.competitivewords.app.R
import com.competitivewords.app.data.*
import com.competitivewords.app.firebase.CloudTurnCheckScheduler
import com.competitivewords.app.firebase.CloudTurnNotificationManager
import com.competitivewords.app.firebase.CloudTurnPush
import com.competitivewords.app.firebase.FirebasePeerTransport
import com.competitivewords.app.firebase.FirestoreMultiplayerRepository
import com.competitivewords.app.firebase.FreeForAllSessionCodec
import com.competitivewords.app.firebase.GrowingBoardSessionCodec
import com.competitivewords.app.firebase.ItemModeSessionCodec
import com.competitivewords.app.firebase.MatchOnScreen
import com.competitivewords.app.firebase.MultiplayerRoomDoc
import com.competitivewords.app.firebase.QuickReactionId
import com.competitivewords.app.firebase.RoomReactionEvent
import com.competitivewords.app.firebase.RoomStatus
import com.competitivewords.app.network.LanSocketTransport
import com.competitivewords.app.network.LocalWebHostServer
import com.competitivewords.app.network.LocalWebHostService
import com.competitivewords.app.network.NearbyConnectionsTransport
import com.competitivewords.app.network.NetworkSettings
import com.competitivewords.app.network.WebActionResult
import com.competitivewords.app.network.WebHostBridge
import com.competitivewords.app.network.WebJoinResult
import com.competitivewords.app.network.WebLobbySnapshot
import com.competitivewords.app.network.RemoteRelayTransport
import com.competitivewords.app.playgames.PlayGamesCoordinator
import com.competitivewords.app.playgames.PlayGamesStatus
import com.competitivewords.core.ai.AiCommentaryEngine
import com.competitivewords.core.ai.AiCommentaryMessage
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.ai.MatchCoach
import com.competitivewords.core.ai.RackLeaveEvaluator
import com.competitivewords.core.board.BoardGeometry
import com.competitivewords.core.engine.AchievementProgress
import com.competitivewords.core.engine.AiLadderProgress
import com.competitivewords.core.engine.BestOfSeriesState
import com.competitivewords.core.engine.DailyChallengeGenerator
import com.competitivewords.core.engine.DailyPuzzleEngine
import com.competitivewords.core.engine.DeterministicBagReplay
import com.competitivewords.core.engine.DuplicateMatchEngine
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.MatchStandings
import com.competitivewords.core.engine.PlayedTileInspection
import com.competitivewords.core.engine.PlayerAnalyticsEngine
import com.competitivewords.core.engine.RackPracticeEngine
import com.competitivewords.core.engine.RackSortMode
import com.competitivewords.core.engine.RackSorter
import com.competitivewords.core.engine.RulesetPresets
import com.competitivewords.core.engine.TileInspector
import com.competitivewords.core.engine.WordBankEngine
import com.competitivewords.core.engine.WordBankEntry
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.protocol.P2pMatchSession
import com.competitivewords.core.tiles.LanguageRegistry
import com.competitivewords.core.util.RulesetCodec
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

enum class ConnectionMode { FIREBASE_CLOUD, PASS_AND_PLAY, LOCAL_WEB_HOST, NEARBY_OFFLINE, LAN_WIFI, USB_DIRECT, INTERNET_WEBRTC, SMS_MMS_RCS, UHF_RADIO }

enum class LobbyGameVariant {
    STANDARD,
    SHIFTY,
    ITEM_MODE,
    GROWING_BOARD,
    FREE_FOR_ALL,
    TERRITORY,
    DRAFT,
    BOMB_SQUARES,
    COOP_CROSSWORD,
    KING_OF_THE_HILL,
    THEME_MODE;

    fun toSpecialModeKindOrNull(): com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind? = when (this) {
        TERRITORY -> com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.TERRITORY
        DRAFT -> com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.DRAFT
        BOMB_SQUARES -> com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.BOMB_SQUARES
        COOP_CROSSWORD -> com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.COOP_CROSSWORD
        KING_OF_THE_HILL -> com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.KING_OF_THE_HILL
        THEME_MODE -> com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.THEME_MODE
        else -> null
    }
}

enum class FfaBoardChoice { BLITZ_11, CLASSIC_15, GROWING }

data class DraftPlacement(
    val coord: Coord,
    val tile: Tile,
    val assignedBlankSymbol: String? = null
)

data class SoloHintSuggestion(
    val words: List<String>,
    val score: Int,
    val placements: List<TilePlacementInput>,
    /** Blanks the suggested play first takes off the board, each for a letter from the rack. */
    val blankExchanges: List<BlankExchange> = emptyList(),
    val isSwapOrPass: Boolean = false,
    val stage: Int = 1,
    val anchorCoord: Coord? = placements.firstOrNull()?.coord,
    val axis: Axis = Axis.HORIZONTAL,
    val isReversed: Boolean = false,
    val hasHouseRuleBonus: Boolean = false,
    val leaveEquity: Double = 0.0,
    val leaveReasonCode: RackLeaveEvaluator.LeaveReasonCode? = null,
    val keptLeaveSymbols: List<String> = emptyList(),
    val coachMode: RackLeaveEvaluator.CoachMode = RackLeaveEvaluator.CoachMode.STRATEGIC_LEAVE
)

data class AppUiState(
    val profile: PlayerProfile,
    val savedRulesets: List<Ruleset>,
    val activeRuleset: Ruleset,
    val installedLexicons: List<LexiconRef>,
    val remoteCatalog: List<DownloadablePackDescriptor> = emptyList(),
    val matchHistory: List<MatchHistoryEntry> = emptyList(),
    val stats: PlayerStatsSummary = PlayerStatsSummary(),
    val networkSettings: NetworkSettings = NetworkSettings(),
    val connectionMode: ConnectionMode = ConnectionMode.FIREBASE_CLOUD,
    val roomCode: String? = null,
    val zeroServerInviteToken: String? = null,
    val zeroServerAnswerToken: String? = null,
    val discoveredLocalLobbies: List<Pair<String, String>> = emptyList(),
    val webHostRunning: Boolean = false,
    val webHostUrls: List<String> = emptyList(),
    /** Where the downloaded WASM app is served beside a LAN match (its own port, so its own origin). */
    val webHostWasmAppUrls: List<String> = emptyList(),
    /** SHA-256 fingerprint of the web host's HTTPS certificate; null when not serving HTTPS. */
    val webHostCertFingerprint: String? = null,
    val webHostRequirePin: Boolean = false,
    val webHostJoinPin: String = "",
    val wasmBundleStatus: WasmBundleStatus = WasmBundleStatus(),
    val wasmBundleDownloading: Boolean = false,
    val wasmBundleProgressText: String? = null,
    val wasmBundleError: String? = null,
    val wasmStandaloneHostRunning: Boolean = false,
    val wasmHostUrls: List<String> = emptyList(),
    val wasmHostCertFingerprint: String? = null,
    val lobbySeats: List<PlayerSeat> = emptyList(),
    val activeMatch: MatchState? = null,
    val draftPlacements: List<DraftPlacement> = emptyList(),
    val draftBlankExchanges: List<BlankExchange> = emptyList(),
    val livePreview: MatchEngine.MovePreviewResult? = null,
    val selectedCursor: Coord? = null,
    val selectedRackTileId: Int? = null,
    val cursorAxis: Axis = Axis.HORIZONTAL,
    val cursorStepDir: Int = 1,
    val pendingBlankCoord: Pair<Coord, Tile>? = null,
    val pendingAmbiguousLoop: MatchEngine.MovePreviewResult.AmbiguousCyclicLoop? = null,
    val pendingOverrideProposals: List<MatchEngine.OverrideProposal> = emptyList(),
    val handoffSeatName: String? = null,
    val statusMessage: String? = null,
    val inspectedTile: PlayedTileInspection? = null,
    val aiCommentary: AiCommentaryMessage? = null,
    val hintLoading: Boolean = false,
    val activeHint: SoloHintSuggestion? = null,
    val coachMode: RackLeaveEvaluator.CoachMode = RackLeaveEvaluator.CoachMode.STRATEGIC_LEAVE,
    val coachingLoading: Boolean = false,
    val missedPlayCoaching: MatchCoach.MissedPlayHighlight? = null,
    val missedPlaysCoaching: List<MatchCoach.MissedPlayHighlight> = emptyList(),
    val coachingEvaluatedMatchId: String? = null,
    val dailyProgress: DailyChallengeProgress = DailyChallengeProgress(),
    val achievements: List<AchievementProgress> = emptyList(),
    val newlyUnlockedBadges: List<AchievementProgress> = emptyList(),
    val newlyUnlockedMatchId: String? = null,
    val analytics: PlayerAnalyticsEngine.AnalyticsReport = PlayerAnalyticsEngine.AnalyticsReport(),
    val aiLadder: AiLadderProgress = AiLadderProgress(),
    val activeSeries: BestOfSeriesState? = null,
    val rackSortMode: RackSortMode = RackSortMode.SHUFFLE,
    val duplicateSession: DuplicateMatchEngine.DuplicateSession? = null,
    val duplicateDrafts: List<DraftPlacement> = emptyList(),
    val duplicatePreview: MatchEngine.MovePreviewResult? = null,
    val duplicateLoading: Boolean = false,
    val duplicateStats: DuplicateMatchEngine.DuplicateStatsSummary = DuplicateMatchEngine.DuplicateStatsSummary(),
    val growingBoardSession: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession? = null,
    val growingBoardDrafts: List<DraftPlacement> = emptyList(),
    val growingBoardBlankExchanges: List<BlankExchange> = emptyList(),
    val growingBoardPreview: MatchEngine.MovePreviewResult? = null,
    val growingBoardBusy: Boolean = false,
    /** The last Growing Board move could not be saved on this device. */
    val growingBoardSaveFailed: Boolean = false,
    val growingBoardConnectionMode: ConnectionMode = ConnectionMode.PASS_AND_PLAY,
    val growingBoardLocalSeatIndex: Int? = null,
    val growingBoardActiveFirebaseRoom: MultiplayerRoomDoc? = null,
    val growingHardOnlineRoom: MultiplayerRoomDoc? = null,
    val growingHardOpenRooms: List<MultiplayerRoomDoc> = emptyList(),
    val growingHardOnlineStatus: String? = null,
    val growingHardOnlineBusy: Boolean = false,
    val growingHardSameRoom: FfaSameRoomState = FfaSameRoomState(growingBoard = true, boardSizeOverride = 0),
    val savedGrowingBoardSlots: List<com.competitivewords.app.data.SavedGrowingBoardSummary> = emptyList(),
    val growingBoardStats: GrowingBoardStatsSummary = GrowingBoardStatsSummary(),
    val freeForAllSession: com.competitivewords.core.engine.FreeForAllEngine.FreeForAllSession? = null,
    val freeForAllDrafts: List<DraftPlacement> = emptyList(),
    val freeForAllBlankExchanges: List<BlankExchange> = emptyList(),
    val freeForAllPreview: MatchEngine.MovePreviewResult? = null,
    val freeForAllBusy: Boolean = false,
    val freeForAllPaused: Boolean = false,
    val freeForAllCollisionSeq: Int = 0,
    val ffaOnlineRoom: MultiplayerRoomDoc? = null,
    val ffaOpenRooms: List<MultiplayerRoomDoc> = emptyList(),
    val ffaOnlineStatus: String? = null,
    val ffaOnlineBusy: Boolean = false,
    val ffaSameRoom: FfaSameRoomState = FfaSameRoomState(),
    val lobbyGameVariant: LobbyGameVariant = LobbyGameVariant.STANDARD,
    val lobbyFfaBoardChoice: FfaBoardChoice = FfaBoardChoice.BLITZ_11,
    val lobbyGrowingBoardMode: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode =
        com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COMPETITIVE,
    val lobbyItemModeEnabled: Boolean = false,
    val lobbyItemBoardSize: Int = 11,
    val lobbyShiftyBoardSize: Int = 11,
    val lobbyShiftyInterval: Int = com.competitivewords.core.engine.ShiftyBoardEngine.DEFAULT_INTERVAL_TURNS,
    val lobbyShiftyLineShiftsEnabled: Boolean = true,
    val lobbyShiftyRingRotationEnabled: Boolean = false,
    val lobbyShiftyRingCenterOnly: Boolean = false,
    val itemModeSession: com.competitivewords.core.engine.ItemModeEngine.ItemModeSession? = null,
    val itemModeDrafts: List<DraftPlacement> = emptyList(),
    val itemModeBlankExchanges: List<BlankExchange> = emptyList(),
    val itemModePreview: MatchEngine.MovePreviewResult? = null,
    val itemModeBusy: Boolean = false,
    val itemModeProgress: com.competitivewords.core.engine.ItemUnlockProgress = com.competitivewords.core.engine.ItemUnlockProgress(),
    val itemModeNewlyUnlocked: List<com.competitivewords.core.engine.ItemType> = emptyList(),
    val itemModePendingItemSplash: com.competitivewords.core.engine.ItemModeEngine.ItemEvent? = null,
    val itemModeConnectionMode: ConnectionMode = ConnectionMode.PASS_AND_PLAY,
    val itemModeHandoffSeatName: String? = null,
    val itemModeLocalSeatIndex: Int? = null,
    val itemModeActiveFirebaseRoom: MultiplayerRoomDoc? = null,
    val pinnedRulesetIds: Set<String> = emptySet(),
    val dailyPuzzle: DailyPuzzleEngine.DailyPuzzleSpec? = null,
    val dailyPuzzleLoading: Boolean = false,
    /** True when today's puzzle couldn't be built from the installed dictionaries. */
    val dailyPuzzleUnavailable: Boolean = false,
    val dailyPuzzleDrafts: List<DraftPlacement> = emptyList(),
    val dailyPuzzlePreview: MatchEngine.MovePreviewResult? = null,
    val dailyPuzzleAttempt: DailyPuzzleEngine.AttemptResult? = null,
    val dailyPuzzleShowOptimal: Boolean = false,
    val dailyPuzzleRackOrder: List<Tile> = emptyList(),
    val gridlockSession: com.competitivewords.core.engine.GridlockEngine.GridlockSession? = null,
    val gridlockSizePreset: com.competitivewords.core.engine.GridlockEngine.GridSizePreset =
        com.competitivewords.core.engine.GridlockEngine.GridSizePreset.LARGE,
    val gridlockLoading: Boolean = false,
    /** Board size whose daily Gridlock couldn't start word-free with the installed dictionaries. */
    val gridlockUnavailableSize: Int? = null,
    val dailyBridgeSession: com.competitivewords.core.engine.DailyBridgeEngine.BridgeSession? = null,
    val dailyBridgeLoading: Boolean = false,
    val boardClearSession: com.competitivewords.core.engine.DailyBoardClearEngine.BoardClearSession? = null,
    val boardClearLoading: Boolean = false,
    val clearBagSession: com.competitivewords.core.engine.ClearBagSolitaireEngine.ClearBagSession? = null,
    val speedBlitzSession: com.competitivewords.core.engine.SpeedBlitzEngine.BlitzSession? = null,
    val specialModeSession: com.competitivewords.core.engine.SpecialModesEngine.SpecialModeSession? = null,
    val selectedSpecialModeSetupKind: com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind? = null,
    val specialModeBusy: Boolean = false,
    /** Unfinished Item Mode, Free-for-All and In-Development games left with Back, newest first. */
    val setAsideGames: List<SetAsideGame> = emptyList(),
    val lobbyCoopTargetScore: Int = com.competitivewords.core.engine.SpecialModesEngine.COOP_DEFAULT_TARGET,
    val lobbyThemeCategory: com.competitivewords.core.engine.ThemeModeEngine.ThemeCategory =
        com.competitivewords.core.engine.ThemeModeEngine.ThemeCategory.FOODS,
    val lobbySelectedCustomThemeId: String? = null,
    val customThemeDictionaries: List<com.competitivewords.core.engine.ThemeModeEngine.CustomThemeDictionary> = emptyList(),
    val lobbyThemeRackSize: Int = com.competitivewords.core.engine.ThemeModeEngine.DEFAULT_RACK_SIZE,
    val wordBank: List<WordBankEntry> = emptyList(),
    val showOnboarding: Boolean = false,
    val isReplayingSameTiles: Boolean = false,
    val usedHintsInActiveMatch: Boolean = false,
    /** Matches in which this phone's own player took a hint: they count for no achievement. */
    val hintedMatchIds: Set<String> = emptySet(),
    val savedMatches: List<ActiveMatchSnapshot> = emptyList(),
    val quickPlaySettings: QuickPlaySettings = QuickPlaySettings(),
    val playGamesStatus: PlayGamesStatus = PlayGamesStatus(),
    /** A Play Games cloud Save or Restore is running, from the accepted tap through export or import. */
    val playGamesBackupBusy: Boolean = false,
    val accessibilitySettings: com.competitivewords.app.ui.theme.AccessibilitySettings = com.competitivewords.app.ui.theme.AccessibilitySettings(),
    val authenticatedUid: String = "",
    val authenticatedEmail: String? = null,
    val myFirebaseRooms: List<MultiplayerRoomDoc> = emptyList(),
    /** The live phone-to-phone match that started from the lobby, so the lobby can open it on every phone. */
    val liveP2pMatchId: String? = null,
    /** The players connected to this phone over a live link, by player ID; they stay after a game ends. */
    val liveLobbyPeers: Map<String, String> = emptyMap(),
    val openFirebaseRooms: List<MultiplayerRoomDoc> = emptyList(),
    val activeFirebaseRoom: MultiplayerRoomDoc? = null,
    val activeCloudReaction: RoomReactionEvent? = null,
    val firebaseBusy: Boolean = false,
    val firebaseError: String? = null,
    val cloudBackupSyncing: Boolean = false,
    val cloudBackupLastSyncedEpochMs: Long? = null,
    val cloudBackupError: String? = null,
    val showGuestUpgradeSyncPrompt: Boolean = false,
    val uhfBand: com.competitivewords.core.util.UhfAcousticModem.UhfBand =
        com.competitivewords.core.util.UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC,
    val usbDirectIp: String = "",
    val usbDirectStatus: String = "",
    val activeLanHostDisplay: String = ""
)

class AppViewModel(
    application: Application,
    private val authenticatedUid: String = "",
    private val authenticatedDisplayName: String? = null,
    private val authenticatedEmail: String? = null,
    /** False when this build has no Google Sign-In, so a Cloud invite can never be joined. */
    private val cloudAccountAvailable: Boolean = true
) : AndroidViewModel(application) {
    private val storage = LocalStorageRepository(application)
    private val lexiconRepo = LexiconPackRepository(application)
    private val wasmBundleRepo = WasmBundleRepository(application)
    private var wasmDownloadJob: Job? = null
    private val firestoreRepo: FirestoreMultiplayerRepository? =
        if (authenticatedUid.isNotBlank()) FirestoreMultiplayerRepository(application) else null
    private val firebaseCoordinator = FirebaseSessionCoordinator(
        repo = firestoreRepo,
        storage = storage,
        authenticatedUid = authenticatedUid,
        scope = viewModelScope
    )
    private val turnNotificationManager = CloudTurnNotificationManager(application)
    /** Whether this phone is registered for turn alerts; null until cloud services start. */
    private var turnPushWanted: Boolean? = null
    private val openMatchIds: () -> Set<String> = {
        gamesOnScreen().let { setOfNotNull(it.standard, it.item, it.growing) }
    }
    private val soloModesCoordinator = SoloModesCoordinator(lexiconRepo)
    private val webHostCoordinator = WebHostLifecycleCoordinator(application)
    private val practiceAndBackup = PracticeAndBackupCoordinator(application, storage, lexiconRepo)
    private val duplicateCoordinator = DuplicateModeCoordinator(storage, lexiconRepo)
    private val growingBoardCoordinator = GrowingBoardCoordinator(storage, lexiconRepo)
    private val gbStateLock = Any()
    private var gbHardOpenRoomsJob: Job? = null
    private var gbHardRoomDocJob: Job? = null
    private var gbHardSnapshotJob: Job? = null
    private var gbHardGuestPendingRequestId: String? = null
    private var gbHardGuestTimeoutJob: Job? = null
    private var gbHardSameRoomInitialized: Boolean = false
    private val growingHardSameRoomCoordinator: GrowingHardSameRoomCoordinator by lazy {
        gbHardSameRoomInitialized = true
        GrowingHardSameRoomCoordinator(
            application = application,
            localPeerIdProvider = { _uiState.value.profile.publicKeyHex },
            localPrivateKeyProvider = { _uiState.value.profile.privateKeyHex },
            displayNameProvider = { _uiState.value.profile.displayName },
            activeRulesetProvider = { _uiState.value.activeRuleset },
            activeLangCodeProvider = { activeLangCode() },
            boardThemeNameProvider = { _uiState.value.accessibilitySettings.boardTheme.name },
            tileThemeNameProvider = { _uiState.value.accessibilitySettings.tileTheme.name },
            installedLexiconsProvider = { _uiState.value.installedLexicons },
            currentSessionProvider = { _uiState.value.growingBoardSession },
            previewProvider = { session, seat, placements, blankExchanges ->
                val baseRack = session.racks[seat].orEmpty()
                val effRack = if (blankExchanges.isNotEmpty()) {
                    MatchEngine.applyBlankExchanges(session.sharedSlot().board, baseRack, blankExchanges)?.second ?: baseRack
                } else {
                    baseRack
                }
                val drafts = placements.mapNotNull { p ->
                    val tile = effRack.firstOrNull { it.id == p.tileId } ?: return@mapNotNull null
                    DraftPlacement(p.coord, tile, p.assignedBlankSymbol)
                }
                growingBoardCoordinator.evaluatePreview(session, drafts, blankExchanges, seatIndex = seat)
                    ?: MatchEngine.MovePreviewResult.Invalid("Place tiles to preview")
            },
            stopClassicWebHost = {
                if (_uiState.value.webHostRunning) stopLocalWebHost()
            },
            onStateChanged = { next ->
                _uiState.value = _uiState.value.copy(growingHardSameRoom = next)
            },
            onIncomingSession = { decoded ->
                applyIncomingSameRoomGrowingHardSession(decoded)
            },
            onHostActionRequest = { fromPeerId, req ->
                handleHostGrowingHardSameRoomActionRequest(fromPeerId, req)
            },
            onGuestActionResponse = { resp ->
                handleGuestGrowingHardSameRoomActionResponse(resp)
            },
            onBrowserPlay = { seatIdx, placements, blankExchanges ->
                handleBrowserGrowingHardPlay(seatIdx, placements, blankExchanges)
            },
            onBrowserSwap = { seatIdx, tileIds ->
                handleBrowserGrowingHardSwap(seatIdx, tileIds)
            }
        )
    }
    private val freeForAllCoordinator = FreeForAllCoordinator(storage, lexiconRepo)
    private val ffaStateLock = Any()
    private val ffaTickRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    private var ffaOpenRoomsJob: Job? = null
    private var ffaRoomDocJob: Job? = null
    private var ffaSnapshotJob: Job? = null
    private var ffaSavedFinishedSessionId: String? = null
    private var ffaGuestPendingRequestId: String? = null
    private var ffaGuestTimeoutJob: Job? = null
    private var ffaSameRoomInitialized: Boolean = false
    private val ffaSameRoomCoordinator: FfaSameRoomCoordinator by lazy {
        ffaSameRoomInitialized = true
        FfaSameRoomCoordinator(
            application = application,
            localPeerIdProvider = { _uiState.value.profile.publicKeyHex },
            localPrivateKeyProvider = { _uiState.value.profile.privateKeyHex },
            displayNameProvider = { _uiState.value.profile.displayName },
            activeRulesetProvider = { _uiState.value.activeRuleset },
            activeLangCodeProvider = { activeLangCode() },
            boardThemeNameProvider = { _uiState.value.accessibilitySettings.boardTheme.name },
            tileThemeNameProvider = { _uiState.value.accessibilitySettings.tileTheme.name },
            activeLexiconProvider = {
                val ruleset = _uiState.value.freeForAllSession?.ruleset ?: _uiState.value.activeRuleset
                activeLexicon ?: soloModesCoordinator.buildCompositeLexicon(
                    ruleset = ruleset,
                    overrides = WordOverrideList("ffa-sameroom", "Free-for-All"),
                    installedLexicons = _uiState.value.installedLexicons
                )
            },
            currentSessionProvider = { _uiState.value.freeForAllSession },
            stopClassicWebHost = {
                if (_uiState.value.webHostRunning) stopLocalWebHost()
            },
            onStateChanged = { next ->
                _uiState.value = _uiState.value.copy(ffaSameRoom = next)
            },
            onIncomingSession = { decoded ->
                applyIncomingSameRoomFfaSession(decoded)
            },
            onHostActionRequest = { fromPeerId, req ->
                handleSameRoomHostActionRequest(fromPeerId, req)
            },
            onGuestActionResponse = { resp ->
                handleSameRoomGuestActionResponse(resp)
            },
            onBrowserPlay = { seatIdx, placements, blankExchanges ->
                handleSameRoomBrowserPlay(seatIdx, placements, blankExchanges)
            },
            onBrowserSwap = { seatIdx, tileIds ->
                handleSameRoomBrowserSwap(seatIdx, tileIds)
            }
        )
    }
    private val itemModeCoordinator = ItemModeCoordinator(storage, lexiconRepo)
    private val itemStateLock = Any()
    private val itemFrenzyTickRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    private var itemAiJob: Job? = null
    private val turnTransferCoordinator = TurnTransferCoordinator()
    private val playGamesCoordinator: PlayGamesCoordinator = PlayGamesCoordinator(
        appContext = application,
        scope = viewModelScope,
        onStatusChanged = { next ->
            _uiState.value = _uiState.value.copy(playGamesStatus = next)
        }
    )

    private val initialAccessibility = storage.loadAccessibilitySettings()
    private val initialQuickPlay = storage.loadQuickPlaySettings()
    private val initialResources = AppLocalization.localizedResourcesFor(application, initialAccessibility.appLanguageCode)
    private val initialProfile = storage.loadOrCreateProfile(
        authenticatedDisplayName?.trim()?.take(40)?.ifBlank { null }
            ?: initialResources.getString(R.string.label_player_default)
    )
    private val initialLexicons = lexiconRepo.listInstalledPacks()
    private val initialRulesets = storage.loadRulesets()
    private val defaultRuleset = initialRulesets.first().let {
        if (it.lexiconRefs.isEmpty()) it.copy(lexiconRefs = listOf(initialLexicons.first())) else it
    }
    private val initialSavedMatches = storage.loadInProgressMatches(initialProfile.publicKeyHex)

    private val initialAchievementsEval = storage.loadAchievements(initialProfile.publicKeyHex)
    private val initialSyncedItemProgress = storage.syncItemProgressWithAchievements(
        initialAchievementsEval.updatedUnlockMap.keys
    ).first

    private val _uiState: MutableStateFlow<AppUiState> = MutableStateFlow(
        AppUiState(
            profile = initialProfile,
            savedRulesets = initialRulesets,
            activeRuleset = defaultRuleset,
            installedLexicons = initialLexicons,
            matchHistory = storage.loadHistory(),
            savedGrowingBoardSlots = growingBoardCoordinator.listSavedSlots(),
            growingBoardStats = storage.loadGrowingBoardStats(),
            itemModeProgress = initialSyncedItemProgress,
            pinnedRulesetIds = storage.loadPinnedRulesetIds(),
            stats = storage.computeStats(initialProfile.publicKeyHex),
            networkSettings = storage.loadNetworkSettings(),
            wasmBundleStatus = wasmBundleRepo.getStatus(),
            connectionMode = if (authenticatedUid.isNotBlank()) ConnectionMode.FIREBASE_CLOUD else ConnectionMode.PASS_AND_PLAY,
            lobbySeats = defaultLobbySeats(initialProfile, initialResources, initialQuickPlay.aiTier, initialQuickPlay.aiStyle),
            dailyProgress = storage.loadDailyProgress(),
            achievements = initialAchievementsEval.items,
            hintedMatchIds = storage.loadHintedMatchIds(),
            analytics = storage.computeAnalytics(initialProfile.publicKeyHex),
            aiLadder = storage.computeAiLadderProgress(initialProfile.publicKeyHex),
            duplicateStats = storage.loadDuplicateStats(),
            customThemeDictionaries = storage.loadCustomThemeDictionaries(),
            wordBank = storage.loadWordBank(),
            showOnboarding = !storage.hasCompletedOnboarding(),
            savedMatches = initialSavedMatches,
            quickPlaySettings = initialQuickPlay,
            playGamesStatus = playGamesCoordinator.initialStatus(),
            accessibilitySettings = initialAccessibility,
            authenticatedUid = authenticatedUid,
            authenticatedEmail = authenticatedEmail
        )
    )
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    private var activeLexicon: CompositeLexicon? = null
    private var localBagTiles: ArrayDeque<Tile> = ArrayDeque()
    private var currentMatchInitialBag: List<Tile> = emptyList()
    private val recentCommentaryIds: ArrayDeque<String> = ArrayDeque()
    private val soloHumanTurnSnapshots: MutableList<MatchCoach.HumanTurnSnapshot> = mutableListOf()
    private var activeDailyIsoDate: String? = null
    private val hostStateLock = Any()
    private val webTokenToPlayerId = ConcurrentHashMap<String, String>()
    private val localRemoteSeatByMatchId = ConcurrentHashMap<String, Int>()
    @Volatile private var lastHandledTurnCode: String? = null
    @Volatile private var latestWebCommentary: AiCommentaryMessage? = null
    private var p2pSession: P2pMatchSession? = null
        set(value) {
            if (field !== value) {
                playedLiveGame = false
                if (_uiState.value.liveLobbyPeers.isNotEmpty()) {
                    _uiState.value = _uiState.value.copy(liveLobbyPeers = emptyMap())
                }
            }
            field = value
        }

    /** True once a game has ended over [p2pSession]: its players are back in a lobby together. */
    @Volatile private var playedLiveGame = false

    /**
     * The live peer-to-peer session when it is the one playing [match]. A finished online match keeps its
     * session until its room is left, and moves in another game must not go to it.
     */
    private fun liveSessionFor(match: MatchState?): P2pMatchSession? =
        p2pSession?.takeIf { session -> match != null && session.state?.matchId == match.matchId }
    private var reliableWrapper: com.competitivewords.core.protocol.ReliablePeerTransport? = null
    private var liveTurnRelayTransport: com.competitivewords.core.protocol.ReliablePeerTransport? = null
    private var nearbyTransport: NearbyConnectionsTransport? = null
    private var lanTransport: LanSocketTransport? = null
    private var usbDirectTransport: com.competitivewords.app.network.UsbDirectTransport? = null
    private var activeLanHostPort: Int = 0
    private var remoteTransport: RemoteRelayTransport? = null
    private var clockTickerJob: Job? = null
    @Volatile
    private var accessibilityDialogClockPaused: Boolean = false

    fun setAccessibilityDialogClockPause(paused: Boolean) {
        accessibilityDialogClockPaused = paused
    }

    fun selectRackTileForTap(tileId: Int?) {
        val current = _uiState.value.selectedRackTileId
        _uiState.value = _uiState.value.copy(
            selectedRackTileId = if (tileId != null && current == tileId) null else tileId,
            statusMessage = null
        )
    }

    fun jumpCursorTo(coord: Coord) {
        val match = _uiState.value.activeMatch ?: return
        val board = match.board
        val clamped = Coord(
            coord.x.coerceIn(0, board.width - 1),
            coord.y.coerceIn(0, board.height - 1)
        )
        _uiState.value = _uiState.value.copy(
            selectedCursor = clamped,
            statusMessage = null
        )
    }
    private var reactionDismissJob: Job? = null

    /** Tells a view model that outlived the activity from one made after Android closed the app. */
    val instanceId: String = UUID.randomUUID().toString()

    /** The match that was open when Android closed the app. Launch then leaves picking a saved match to it. */
    @Volatile
    private var reopeningMatchId: String? = null

    /**
     * Loads the match that was on screen when Android closed the app, in place of the saved match that
     * launch would pick. [onGone] runs when that match is no longer saved.
     */
    fun reopenMatchAfterRestart(matchId: String, onGone: () -> Unit) {
        val openNow = _uiState.value.activeMatch?.matchId
        if (openNow == matchId) return
        reopeningMatchId = matchId
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                storage.loadInProgressMatch(matchId)?.takeIf {
                    it.state.status == MatchStatus.IN_PROGRESS || it.state.status == MatchStatus.PAUSED_DISCONNECTED
                }?.let { it to lexiconForSnapshot(it) }
            }
            // An invite or a link may have opened something else in the meantime.
            if (_uiState.value.activeMatch?.matchId != openNow) return@launch
            if (saved != null) loadSnapshotIntoActiveState(saved.first, preloadedLexicon = saved.second) else onGone()
        }
    }

    private fun lexiconForSnapshot(snap: ActiveMatchSnapshot): CompositeLexicon {
        val ruleset = snap.state.ruleset
        val installed = _uiState.value.installedLexicons
        val resolvedLexIds = ruleset.lexiconRefs.map { it.id }.ifEmpty {
            ruleset.languageCodes.mapNotNull { lang ->
                installed.firstOrNull { it.languageCode.equals(lang, ignoreCase = true) }?.id
            }.ifEmpty { installed.take(1).map { it.id } }
        }
        return lexiconRepo.buildCompositeLexicon(
            lexiconIds = resolvedLexIds,
            splitDigraphs = ruleset.splitDigraphsInMixedLanguage && ruleset.languageCodes.size > 1,
            overrides = snap.state.activeOverrides
        )
    }

    init {
        viewModelScope.launch {
            val savedSnap = withContext(Dispatchers.IO) {
                val snap = storage.loadInProgressMatches(_uiState.value.profile.publicKeyHex).firstOrNull()
                if (snap != null && (snap.state.status == MatchStatus.IN_PROGRESS || snap.state.status == MatchStatus.PAUSED_DISCONNECTED)) {
                    snap to lexiconForSnapshot(snap)
                } else {
                    if (snap != null) {
                        storage.deleteInProgressMatch(snap.state.matchId)
                    }
                    try { lexiconRepo.ensureBundledEnglishLoaded() } catch (_: Throwable) {}
                    null
                }
            }
            val refreshedLexicons = lexiconRepo.listInstalledPacks()
            val refreshedById = refreshedLexicons.associateBy { it.id }
            val currentActiveRuleset = _uiState.value.activeRuleset
            val updatedActiveRuleset = currentActiveRuleset.copy(
                lexiconRefs = currentActiveRuleset.lexiconRefs.map { refreshedById[it.id] ?: it }
            )
            val savedMatchesNow = storage.loadInProgressMatches(_uiState.value.profile.publicKeyHex)
            // An atomic update: a game started right after opening the app arrives from another thread, and
            // copying an older state over it would leave that game starting forever.
            _uiState.update {
                it.copy(
                    installedLexicons = refreshedLexicons,
                    activeRuleset = updatedActiveRuleset,
                    savedMatches = savedMatchesNow
                )
            }
            if (savedSnap != null && _uiState.value.activeMatch == null && reopeningMatchId == null) {
                loadSnapshotIntoActiveState(savedSnap.first, preloadedLexicon = savedSnap.second)
            }
        }
        keepStatsInStepWithHistory()
        startCloudServices()
    }

    /** Every mode adds its finished games to the history; the stats follow from it, whichever mode it was. */
    private fun keepStatsInStepWithHistory() {
        viewModelScope.launch {
            // Compared by reference: the list is replaced when it changes, and comparing long histories is slow.
            _uiState.map { it.matchHistory }.distinctUntilChanged { old, new -> old === new }.drop(1).collect {
                val pk = _uiState.value.profile.publicKeyHex
                val (stats, analytics, ladder) = withContext(Dispatchers.IO) {
                    Triple(storage.computeStats(pk), storage.computeAnalytics(pk), storage.computeAiLadderProgress(pk))
                }
                _uiState.update { it.copy(stats = stats, analytics = analytics, aiLadder = ladder) }
            }
        }
    }

    /** Starts turn polling and the account room/backup observers for the signed-in user. */
    private fun startCloudServices() {
        if (firebaseCoordinator.isEnabled) {
            CloudTurnCheckScheduler.syncSchedule(
                getApplication(),
                enabled = _uiState.value.accessibilitySettings.enableTurnNotifications
            )
            MatchOnScreen.track(openMatchIds)
            syncTurnPush()
            firebaseCoordinator.startAccountObservers(
                profile = _uiState.value.profile,
                onMyRoomsChanged = { rooms ->
                    val current = _uiState.value
                    turnNotificationManager.onMyRoomsUpdated(
                        rooms = rooms,
                        myUid = authenticatedUid,
                        viewedMatchIds = MatchOnScreen.viewedMatchIds(),
                        notificationsEnabled = current.accessibilitySettings.enableTurnNotifications
                    )
                    _uiState.value = current.copy(myFirebaseRooms = rooms)
                },
                onOpenRoomsChanged = { rooms ->
                    _uiState.value = _uiState.value.copy(openFirebaseRooms = rooms)
                },
                onCloudBackupRestored = { _ ->
                    reloadLocalProgressIntoUiState()
                },
                onCloudSyncStatusChanged = { syncing, epochMs, err ->
                    _uiState.value = _uiState.value.copy(
                        cloudBackupSyncing = syncing,
                        cloudBackupLastSyncedEpochMs = epochMs ?: _uiState.value.cloudBackupLastSyncedEpochMs,
                        cloudBackupError = err
                    )
                }
            )
        }
    }

    /** Registers this phone for turn alerts, or removes it, when the setting or Android's permission changed. */
    private fun syncTurnPush() {
        if (!firebaseCoordinator.isEnabled) return
        val wanted = _uiState.value.accessibilitySettings.enableTurnNotifications &&
            CloudTurnNotificationManager.hasNotificationPermission(getApplication())
        if (wanted == turnPushWanted) return
        turnPushWanted = wanted
        CloudTurnPush.sync(getApplication(), wanted)
    }

    private fun reloadLocalProgressIntoUiState(statusMessageOverride: String? = null) {
        val acc = storage.loadAccessibilitySettings()
        val newRes = AppLocalization.localizedResourcesFor(getApplication(), acc.appLanguageCode)
        val prof = storage.loadOrCreateProfile(newRes.getString(R.string.label_player_default))
        val rulesets = storage.loadRulesets()
        val currentActive = _uiState.value.activeRuleset
        val nextActive = rulesets.firstOrNull { it.id == currentActive.id } ?: rulesets.first().let { r ->
            if (r.lexiconRefs.isEmpty()) r.copy(lexiconRefs = _uiState.value.installedLexicons.take(1)) else r
        }
        val achEval = storage.loadAchievements(prof.publicKeyHex)
        val syncedItemProg = storage.syncItemProgressWithAchievements(achEval.updatedUnlockMap.keys).first
        _uiState.value = _uiState.value.copy(
            profile = prof,
            savedRulesets = rulesets,
            activeRuleset = nextActive,
            matchHistory = storage.loadHistory(),
            stats = storage.computeStats(prof.publicKeyHex),
            analytics = storage.computeAnalytics(prof.publicKeyHex),
            aiLadder = storage.computeAiLadderProgress(prof.publicKeyHex),
            dailyProgress = storage.loadDailyProgress(),
            achievements = achEval.items,
            hintedMatchIds = storage.loadHintedMatchIds(),
            duplicateStats = storage.loadDuplicateStats(),
            growingBoardStats = storage.loadGrowingBoardStats(),
            itemModeProgress = syncedItemProg,
            pinnedRulesetIds = storage.loadPinnedRulesetIds(),
            savedGrowingBoardSlots = growingBoardCoordinator.listSavedSlots(),
            customThemeDictionaries = storage.loadCustomThemeDictionaries(),
            wordBank = storage.loadWordBank(),
            accessibilitySettings = acc,
            quickPlaySettings = storage.loadQuickPlaySettings(),
            savedMatches = storage.loadInProgressMatches(prof.publicKeyHex),
            statusMessage = statusMessageOverride ?: _uiState.value.statusMessage
        )
    }

    fun triggerGuestUpgradePromptIfLocalDataExists() {
        if (!firebaseCoordinator.isEnabled) return
        val state = _uiState.value
        val hasCustomRulesets = state.savedRulesets.any { !it.isBuiltIn }
        val hasLocalData = state.matchHistory.isNotEmpty() ||
            state.savedMatches.isNotEmpty() ||
            hasCustomRulesets ||
            state.customThemeDictionaries.isNotEmpty() ||
            state.wordBank.isNotEmpty()
        if (hasLocalData) {
            _uiState.value = state.copy(showGuestUpgradeSyncPrompt = true)
        }
    }

    fun confirmGuestUpgradeSync() {
        _uiState.value = _uiState.value.copy(showGuestUpgradeSyncPrompt = false)
        syncCloudBackupNow(showStatus = true)
    }

    fun dismissGuestUpgradeSync() {
        _uiState.value = _uiState.value.copy(showGuestUpgradeSyncPrompt = false)
    }

    fun syncCloudBackupNow(showStatus: Boolean = true) {
        if (!firebaseCoordinator.isEnabled) return
        val state = _uiState.value
        firebaseCoordinator.scheduleCloudBackupUpload(
            profile = state.profile,
            matchesPlayed = state.stats.matchesPlayed,
            wins = state.stats.wins,
            customRulesetCount = state.savedRulesets.count { !it.isBuiltIn }
        ) { syncing, epochMs, err ->
            _uiState.value = _uiState.value.copy(
                cloudBackupSyncing = syncing,
                cloudBackupLastSyncedEpochMs = epochMs ?: _uiState.value.cloudBackupLastSyncedEpochMs,
                cloudBackupError = err,
                statusMessage = when {
                    !showStatus -> _uiState.value.statusMessage
                    !syncing && err == null && epochMs != null -> res().getString(R.string.cloud_backup_save_ok)
                    !syncing && err != null -> res().getString(R.string.backup_error, err)
                    else -> _uiState.value.statusMessage
                }
            )
        }
    }

    fun restoreCloudBackupNow() {
        if (!firebaseCoordinator.isEnabled) return
        _uiState.value = _uiState.value.copy(cloudBackupSyncing = true, cloudBackupError = null)
        viewModelScope.launch {
            val result = firebaseCoordinator.restoreCloudBackupNow(
                localPlayerId = _uiState.value.profile.publicKeyHex,
                overwriteSettings = true
            )
            result.onSuccess { sections ->
                if (sections == 0) {
                    _uiState.value = _uiState.value.copy(
                        cloudBackupSyncing = false,
                        statusMessage = res().getString(R.string.pgs_cloud_empty)
                    )
                } else {
                    reloadLocalProgressIntoUiState(
                        statusMessageOverride = res().getString(R.string.pgs_cloud_restore_ok, sections)
                    )
                    _uiState.value = _uiState.value.copy(
                        cloudBackupSyncing = false,
                        cloudBackupLastSyncedEpochMs = System.currentTimeMillis()
                    )
                }
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    cloudBackupSyncing = false,
                    cloudBackupError = err.localizedMessage,
                    statusMessage = res().getString(R.string.backup_error, err.localizedMessage ?: "Restore failed")
                )
            }
        }
    }

    private fun refreshSavedMatchesList() {
        val pk = _uiState.value.profile.publicKeyHex
        _uiState.value = _uiState.value.copy(
            savedMatches = storage.loadInProgressMatches(pk)
        )
    }

    /**
     * True once [match] is played through its cloud room. The room holds the game then: a copy on this phone
     * would go stale, and reopening it would show every rack and no longer reach the other players.
     */
    private fun isKeptInCloudRoom(match: MatchState): Boolean =
        isActiveFirebaseCloudMatch() &&
            _uiState.value.activeFirebaseRoom?.matchId == match.matchId &&
            !isAwaitingCloudPlayers(match)

    private fun persistCurrentMatch(state: MatchState) {
        if (isKeptInCloudRoom(state)) return
        storage.saveActiveMatch(
            state = state,
            remainingBagTiles = localBagTiles.toList(),
            initialBagTiles = currentMatchInitialBag,
            isReplay = _uiState.value.isReplayingSameTiles,
            usedHints = _uiState.value.usedHintsInActiveMatch,
            connectionModeName = _uiState.value.connectionMode.name,
            dailyIsoDate = activeDailyIsoDate,
            localRemoteSeatIndex = localRemoteSeatByMatchId[state.matchId]
        )
        refreshSavedMatchesList()
    }

    private fun removeSavedMatchSlot(matchId: String) {
        storage.deleteInProgressMatch(matchId)
        refreshSavedMatchesList()
    }

    fun isAtSavedMatchCapacity(): Boolean = storage.isAtSavedMatchCapacity()

    fun resumeSavedMatch(matchId: String): Boolean {
        val snap = storage.loadInProgressMatch(matchId) ?: return false
        if (snap.state.status != MatchStatus.IN_PROGRESS && snap.state.status != MatchStatus.PAUSED_DISCONNECTED) {
            removeSavedMatchSlot(matchId)
            return false
        }
        // Save currently active match if it's a different in-progress game
        val current = _uiState.value.activeMatch
        if (current != null && current.matchId != matchId &&
            (current.status == MatchStatus.IN_PROGRESS || current.status == MatchStatus.PAUSED_DISCONNECTED)
        ) {
            persistCurrentMatch(current)
        }
        leaveLiveLobbyForOwnGame()
        loadSnapshotIntoActiveState(snap)
        return true
    }

    /** Returns true when the saved game was removed from disk. */
    fun abandonSavedMatch(matchId: String): Boolean {
        synchronized(hostStateLock) {
            val removed = storage.deleteInProgressMatch(matchId)
            val remaining = storage.loadInProgressMatches(_uiState.value.profile.publicKeyHex)
            if (!removed) {
                // The slot is still on disk: keep everything as it was so nothing acts as if it's gone.
                _uiState.value = _uiState.value.copy(savedMatches = remaining)
                return false
            }
            val wasActive = _uiState.value.activeMatch?.matchId == matchId
            if (wasActive) {
                clockTickerJob?.cancel()
                clockTickerJob = null
                activeDailyIsoDate = null
            }
            _uiState.value = _uiState.value.copy(
                activeMatch = if (wasActive) null else _uiState.value.activeMatch,
                draftPlacements = if (wasActive) emptyList() else _uiState.value.draftPlacements,
                livePreview = if (wasActive) null else _uiState.value.livePreview,
                savedMatches = remaining
            )
            bumpWebStateVersion()
            return true
        }
    }

    /** Whoever opens a saved pass-and-play game may not be the player whose turn it is, so cover the rack. */
    private fun resumeHandoffSeatName(match: MatchState, mode: ConnectionMode): String? {
        if (mode == ConnectionMode.FIREBASE_CLOUD || isRemoteTurnExchangeMode(mode)) return null
        val active = match.activePlayerSeat
        if (match.status != MatchStatus.IN_PROGRESS || active.kind != PlayerKind.HUMAN || isOtherDeviceHumanSeat(active)) return null
        val humansOnThisPhone = match.seats.count { it.kind == PlayerKind.HUMAN && !isOtherDeviceHumanSeat(it) }
        return active.displayName.takeIf { humansOnThisPhone > 1 }
    }

    private fun loadSnapshotIntoActiveState(
        snap: ActiveMatchSnapshot,
        preloadedLexicon: CompositeLexicon? = null
    ) {
        val ruleset = snap.state.ruleset
        val installed = _uiState.value.installedLexicons
        val resolvedLexIds = ruleset.lexiconRefs.map { it.id }.ifEmpty {
            ruleset.languageCodes.mapNotNull { lang ->
                installed.firstOrNull { it.languageCode.equals(lang, ignoreCase = true) }?.id
            }.ifEmpty { installed.take(1).map { it.id } }
        }
        val lex = preloadedLexicon ?: lexiconRepo.buildCompositeLexicon(
            lexiconIds = resolvedLexIds,
            splitDigraphs = ruleset.splitDigraphsInMixedLanguage && ruleset.languageCodes.size > 1,
            overrides = snap.state.activeOverrides
        )
        val restoredMode = runCatching { ConnectionMode.valueOf(snap.connectionModeName) }
            .getOrDefault(ConnectionMode.PASS_AND_PLAY)
        // Games saved before hints were noted by player: with one person playing, the hint was theirs.
        if (snap.usedHints && snap.state.seats.count { it.kind == PlayerKind.HUMAN } <= 1) noteOwnHint(snap.state.matchId)
        synchronized(hostStateLock) {
            activeLexicon = lex
            localBagTiles = ArrayDeque(snap.remainingBagTiles)
            currentMatchInitialBag = snap.initialBagTiles
            activeDailyIsoDate = snap.dailyIsoDate
            snap.localRemoteSeatIndex?.let { localRemoteSeatByMatchId[snap.state.matchId] = it }
            recentCommentaryIds.clear()
            soloHumanTurnSnapshots.clear()
            latestWebCommentary = null
            _uiState.value = _uiState.value.copy(
                connectionMode = restoredMode,
                activeRuleset = ruleset,
                activeMatch = applyActiveRackSortIfNeeded(snap.state),
                draftPlacements = emptyList(),
                draftBlankExchanges = emptyList(),
                livePreview = null,
                pendingBlankCoord = null,
                pendingAmbiguousLoop = null,
                handoffSeatName = resumeHandoffSeatName(snap.state, restoredMode),
                inspectedTile = null,
                aiCommentary = null,
                activeHint = null,
                hintLoading = false,
                isReplayingSameTiles = snap.isReplay,
                usedHintsInActiveMatch = snap.usedHints,
                selectedCursor = snap.state.board.startZone.squares().first(),
                savedMatches = storage.loadInProgressMatches(_uiState.value.profile.publicKeyHex)
            )
            bumpWebStateVersion()
        }
        if (snap.state.seats.any { it.kind == PlayerKind.AI }) {
            viewModelScope.launch(Dispatchers.Default) { lex.root }
        }
        ensureClockTickerRunning()
        maybeTriggerAiTurn()
    }

    private fun restoreSavedMatchIfAvailable() {
        val snap = storage.loadInProgressMatches(_uiState.value.profile.publicKeyHex).firstOrNull() ?: return
        if (snap.state.status != MatchStatus.IN_PROGRESS && snap.state.status != MatchStatus.PAUSED_DISCONNECTED) {
            removeSavedMatchSlot(snap.state.matchId)
            return
        }
        loadSnapshotIntoActiveState(snap)
    }

    private fun res(): Resources = AppLocalization.localizedResourcesFor(
        getApplication(),
        _uiState.value.accessibilitySettings.appLanguageCode
    )

    private fun activeLangCode(): String = AppLocalization.resolveLanguageCode(
        getApplication(),
        _uiState.value.accessibilitySettings.appLanguageCode
    )

    private fun defaultLobbySeats(
        profile: PlayerProfile,
        resources: Resources = res(),
        aiTier: Int = 5,
        aiStyle: AiStyle = AiStyle.BALANCED
    ): List<PlayerSeat> {
        val clamped = aiTier.coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)
        return listOf(
            PlayerSeat(0, profile.publicKeyHex, profile.displayName, PlayerKind.HUMAN),
            PlayerSeat(
                1,
                "ai-tier-$clamped",
                AppLocalization.computerSeatName(resources, clamped),
                PlayerKind.AI,
                aiTier = clamped,
                aiRunnerPeerId = profile.publicKeyHex,
                aiStyle = aiStyle
            )
        )
    }

    fun updateProfile(displayName: String, avatarColorHex: Long) {
        val cleanName = displayName.trim().ifEmpty { res().getString(R.string.label_player_default) }
        val updated = _uiState.value.profile.copy(
            displayName = cleanName,
            avatarColorHex = avatarColorHex
        )
        storage.saveProfile(updated)
        val updatedSeats = _uiState.value.lobbySeats.map { seat ->
            if (seat.playerId == updated.publicKeyHex) seat.copy(displayName = cleanName) else seat
        }
        _uiState.value = _uiState.value.copy(profile = updated, lobbySeats = updatedSeats)
        firebaseCoordinator.syncProfileUpdate(updated)
    }

    fun updateAccessibilitySettings(settings: com.competitivewords.app.ui.theme.AccessibilitySettings) {
        val prev = _uiState.value.accessibilitySettings
        val prevLang = prev.appLanguageCode
        storage.saveAccessibilitySettings(settings)
        var nextSeats = _uiState.value.lobbySeats
        if (prevLang != settings.appLanguageCode) {
            val oldRes = AppLocalization.localizedResourcesFor(getApplication(), prevLang)
            val newRes = AppLocalization.localizedResourcesFor(getApplication(), settings.appLanguageCode)
            nextSeats = nextSeats.map { seat ->
                if (seat.kind == PlayerKind.AI) {
                    val tier = seat.aiTier ?: 5
                    if (seat.displayName == AppLocalization.computerSeatName(oldRes, tier)) {
                        seat.copy(displayName = AppLocalization.computerSeatName(newRes, tier))
                    } else seat
                } else seat
            }
            bumpWebStateVersion()
        }
        if (prevLang != settings.appLanguageCode || prev.boardTheme != settings.boardTheme || prev.tileTheme != settings.tileTheme) {
            bumpWebStateVersion()
        }
        if (prev.enableTurnNotifications != settings.enableTurnNotifications) {
            CloudTurnCheckScheduler.syncSchedule(
                getApplication(),
                enabled = firebaseCoordinator.isEnabled && settings.enableTurnNotifications
            )
        }
        _uiState.value = _uiState.value.copy(
            accessibilitySettings = settings,
            lobbySeats = nextSeats,
            aiCommentary = if (settings.enableAiMessages) _uiState.value.aiCommentary else null
        )
        syncTurnPush()
        if (prev.themePreference != settings.themePreference ||
            prev.boardTheme != settings.boardTheme ||
            prev.tileTheme != settings.tileTheme ||
            prev.highContrast != settings.highContrast
        ) {
            recordAchievementProgress { it.copy(themeCustomizedCount = it.themeCustomizedCount + 1) }
        }
    }

    /** Returns false (and keeps the previous settings) when storage refuses the write. */
    fun updateNetworkSettings(settings: NetworkSettings): Boolean {
        val saved = runCatching { storage.saveNetworkSettings(settings) }
        if (saved.isFailure) {
            android.util.Log.w("AppViewModel", "Could not save network settings", saved.exceptionOrNull())
            postStatus(res().getString(R.string.settings_signaling_url_save_failed))
            return false
        }
        _uiState.update { it.copy(networkSettings = settings) }
        return true
    }

    fun selectRuleset(ruleset: Ruleset) {
        _uiState.value = _uiState.value.copy(activeRuleset = ruleset)
        bumpWebStateVersion()
    }

    fun saveRuleset(ruleset: Ruleset) {
        val target = if (ruleset.isBuiltIn) {
            ruleset.copy(
                id = UUID.randomUUID().toString(),
                name = Ruleset.autoGeneratedName(
                    ruleset.boardWidth,
                    ruleset.boardHeight,
                    ruleset.topology,
                    ruleset.bonusLayout.kind,
                    ruleset.languageCodes
                )
            )
        } else {
            ruleset.copy(name = Ruleset.sanitizeName(ruleset.name))
        }
        storage.saveRuleset(target)
        val refreshedRulesets = storage.loadRulesets()
        val eval = storage.syncCustomRulesetAchievements(
            localPlayerId = _uiState.value.profile.publicKeyHex,
            customRulesetCount = refreshedRulesets.count { !it.isBuiltIn }
        )
        val (syncedItemProg, _) = storage.syncItemProgressWithAchievements(eval.updatedUnlockMap.keys)
        _uiState.value = _uiState.value.copy(
            activeRuleset = target,
            savedRulesets = refreshedRulesets,
            achievements = eval.items,
            itemModeProgress = syncedItemProg,
            statusMessage = res().getString(R.string.status_saved_ruleset, target.name)
        )
        bumpWebStateVersion()
        syncCloudBackupNow(showStatus = false)
    }

    fun deleteRuleset(rulesetId: String) {
        if (rulesetId == Ruleset.CLASSIC_ID) {
            postStatus(res().getString(R.string.status_classic_undeletable))
            return
        }
        storage.deleteRuleset(rulesetId)
        val refreshed = storage.loadRulesets()
        val nextActive = if (_uiState.value.activeRuleset.id == rulesetId) refreshed.first() else _uiState.value.activeRuleset
        _uiState.value = _uiState.value.copy(
            savedRulesets = refreshed,
            activeRuleset = nextActive,
            pinnedRulesetIds = storage.loadPinnedRulesetIds(),
            statusMessage = res().getString(R.string.status_deleted_ruleset)
        )
        bumpWebStateVersion()
        syncCloudBackupNow(showStatus = false)
    }

    fun togglePinnedRuleset(rulesetId: String) {
        val nextPinned = storage.togglePinnedRulesetId(rulesetId)
        _uiState.value = _uiState.value.copy(pinnedRulesetIds = nextPinned)
        syncCloudBackupNow(showStatus = false)
    }

    fun setConnectionMode(mode: ConnectionMode) {
        _uiState.value = _uiState.value.copy(connectionMode = mode)
        if (playedLiveGame) seatLiveLobby(_uiState.value.lobbySeats)
    }

    private fun resolveActiveLanguageLexicons(state: AppUiState): Triple<List<String>, List<LexiconRef>, Boolean> {
        val active = state.activeRuleset
        val langs = active.languageCodes.ifEmpty { listOf("en") }
        val installed = state.installedLexicons
        val lexRefs = active.lexiconRefs.ifEmpty {
            langs.mapNotNull { code ->
                installed.firstOrNull { it.languageCode.equals(code, ignoreCase = true) }
            }.ifEmpty { installed.take(1) }
        }
        return Triple(langs, lexRefs, active.splitDigraphsInMixedLanguage)
    }

    private fun buildIsolatedStandardRuleset(state: AppUiState): Ruleset {
        val (langs, lexRefs, splitDigraphs) = resolveActiveLanguageLexicons(state)
        return Ruleset.classic(lexiconRefs = lexRefs).copy(
            languageCodes = langs,
            splitDigraphsInMixedLanguage = splitDigraphs
        )
    }

    private fun buildIsolatedShiftyRuleset(
        state: AppUiState,
        boardSize: Int = state.lobbyShiftyBoardSize,
        intervalTurns: Int = state.lobbyShiftyInterval,
        lineShiftsEnabled: Boolean = state.lobbyShiftyLineShiftsEnabled,
        ringRotationEnabled: Boolean = state.lobbyShiftyRingRotationEnabled,
        ringCenterOnly: Boolean = state.lobbyShiftyRingCenterOnly
    ): Ruleset {
        val clampedInterval = intervalTurns.coerceIn(2, 12)
        val clampedSize = boardSize.coerceIn(7, 25)
        val effLine = if (!lineShiftsEnabled && !ringRotationEnabled) true else lineShiftsEnabled
        val (langs, lexRefs, splitDigraphs) = resolveActiveLanguageLexicons(state)
        return Ruleset(
            id = "shifty-${clampedSize}x${clampedSize}-${clampedInterval}t",
            name = res().getString(R.string.shifty_ruleset_name_format, clampedSize, clampedSize, clampedInterval),
            boardWidth = clampedSize,
            boardHeight = clampedSize,
            topology = BoardTopology(wrapHorizontal = false, wrapVertical = false),
            bonusLayout = BonusLayoutSpec(
                kind = BonusLayoutKind.SCALED_CLASSIC,
                seed = System.currentTimeMillis() and 0xFFFFL
            ),
            languageCodes = langs,
            lexiconRefs = lexRefs,
            splitDigraphsInMixedLanguage = splitDigraphs,
            rackSize = 7,
            fullRackBonus = if (clampedSize <= 11) 45 else 50,
            minBagSizeForSwap = if (clampedSize <= 9) 4 else 5,
            shiftyIntervalTurns = clampedInterval,
            shiftyLineShiftsEnabled = effLine,
            shiftyRingRotationEnabled = ringRotationEnabled,
            shiftyRingCenterOnly = ringCenterOnly
        )
    }

    private fun buildLobbyItemRuleset(state: AppUiState): Ruleset {
        val (langs, lexRefs, splitDigraphs) = resolveActiveLanguageLexicons(state)
        return com.competitivewords.core.engine.ItemModeEngine.buildBalancedRuleset(
            boardWidth = state.lobbyItemBoardSize,
            boardHeight = state.lobbyItemBoardSize,
            languageCodes = langs,
            lexiconRefs = lexRefs,
            splitDigraphsInMixedLanguage = splitDigraphs
        )
    }

    private fun buildLobbyGrowingRuleset(state: AppUiState): Ruleset {
        val (langs, lexRefs, splitDigraphs) = resolveActiveLanguageLexicons(state)
        return com.competitivewords.core.engine.GrowingBoardEngine.buildBalancedRuleset(
            mode = state.lobbyGrowingBoardMode,
            hardModeDecay = false,
            languageCodes = langs,
            lexiconRefs = lexRefs,
            splitDigraphsInMixedLanguage = splitDigraphs
        )
    }

    fun setLobbyGameVariant(variant: LobbyGameVariant) {
        synchronized(hostStateLock) {
            _uiState.value = _uiState.value.copy(
                lobbyGameVariant = variant,
                lobbyItemModeEnabled = (variant == LobbyGameVariant.ITEM_MODE)
            )
            bumpWebStateVersion()
        }
    }

    fun setLobbyFfaBoardChoice(choice: FfaBoardChoice) {
        _uiState.value = _uiState.value.copy(lobbyFfaBoardChoice = choice)
    }

    fun setLobbyItemModeEnabled(enabled: Boolean) {
        setLobbyGameVariant(if (enabled) LobbyGameVariant.ITEM_MODE else LobbyGameVariant.STANDARD)
    }

    fun setLobbyGrowingBoardMode(mode: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode) {
        val resolved = if (mode == com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.SOLO) {
            com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COMPETITIVE
        } else {
            mode
        }
        synchronized(hostStateLock) {
            _uiState.value = _uiState.value.copy(lobbyGrowingBoardMode = resolved)
            bumpWebStateVersion()
        }
    }

    fun setLobbyShiftyInterval(intervalTurns: Int) {
        synchronized(hostStateLock) {
            val clamped = intervalTurns.coerceIn(2, 12)
            _uiState.value = _uiState.value.copy(lobbyShiftyInterval = clamped)
            bumpWebStateVersion()
        }
    }

    fun setLobbyShiftyShiftOptions(
        lineShiftsEnabled: Boolean,
        ringRotationEnabled: Boolean,
        ringCenterOnly: Boolean
    ) {
        synchronized(hostStateLock) {
            // Ensure at least one shift mechanism remains enabled
            val effLine = if (!lineShiftsEnabled && !ringRotationEnabled) true else lineShiftsEnabled
            _uiState.value = _uiState.value.copy(
                lobbyShiftyLineShiftsEnabled = effLine,
                lobbyShiftyRingRotationEnabled = ringRotationEnabled,
                lobbyShiftyRingCenterOnly = ringCenterOnly
            )
            bumpWebStateVersion()
        }
    }

    fun openLobbyForShifty(
        intervalTurns: Int = com.competitivewords.core.engine.ShiftyBoardEngine.DEFAULT_INTERVAL_TURNS,
        boardSize: Int = 11,
        lineShiftsEnabled: Boolean = true,
        ringRotationEnabled: Boolean = false,
        ringCenterOnly: Boolean = false
    ) {
        val clampedInterval = intervalTurns.coerceIn(2, 12)
        val clampedSize = boardSize.coerceIn(7, 25)
        val effLine = if (!lineShiftsEnabled && !ringRotationEnabled) true else lineShiftsEnabled
        synchronized(hostStateLock) {
            _uiState.value = _uiState.value.copy(
                lobbyGameVariant = LobbyGameVariant.SHIFTY,
                lobbyItemModeEnabled = false,
                lobbyShiftyBoardSize = clampedSize,
                lobbyShiftyInterval = clampedInterval,
                lobbyShiftyLineShiftsEnabled = effLine,
                lobbyShiftyRingRotationEnabled = ringRotationEnabled,
                lobbyShiftyRingCenterOnly = ringCenterOnly
            )
            bumpWebStateVersion()
        }
    }

    fun openLobbyForItemMode(boardSize: Int = 11) {
        val clampedSize = boardSize.coerceIn(
            com.competitivewords.core.engine.ItemModeEngine.MIN_BOARD_SIZE,
            com.competitivewords.core.engine.ItemModeEngine.MAX_BOARD_SIZE
        )
        synchronized(hostStateLock) {
            _uiState.value = _uiState.value.copy(
                lobbyGameVariant = LobbyGameVariant.ITEM_MODE,
                lobbyItemModeEnabled = true,
                lobbyItemBoardSize = clampedSize
            )
            bumpWebStateVersion()
        }
    }

    fun openLobbyForGrowingBoard(
        mode: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode =
            com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COMPETITIVE
    ) {
        val resolved = if (mode == com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.SOLO) {
            com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COMPETITIVE
        } else {
            mode
        }
        synchronized(hostStateLock) {
            _uiState.value = _uiState.value.copy(
                lobbyGameVariant = LobbyGameVariant.GROWING_BOARD,
                lobbyGrowingBoardMode = resolved,
                lobbyItemModeEnabled = false
            )
            bumpWebStateVersion()
        }
    }

    fun updateLobbySeats(seats: List<PlayerSeat>) {
        synchronized(hostStateLock) {
            _uiState.value = _uiState.value.copy(lobbySeats = seats)
            bumpWebStateVersion()
        }
    }

    fun updateAiSeat(seatIndex: Int, displayName: String, aiTier: Int, aiStyle: AiStyle = AiStyle.BALANCED) {
        synchronized(hostStateLock) {
            val clampedTier = aiTier.coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)
            val cleanName = Ruleset.sanitizeName(displayName).ifBlank {
                AppLocalization.computerSeatName(res(), clampedTier)
            }
            val updated = _uiState.value.lobbySeats.map { seat ->
                if (seat.seatIndex == seatIndex && seat.kind == PlayerKind.AI) {
                    seat.copy(displayName = cleanName, aiTier = clampedTier, aiStyle = aiStyle)
                } else {
                    seat
                }
            }
            _uiState.value = _uiState.value.copy(lobbySeats = updated)
            bumpWebStateVersion()
        }
    }

    fun removeSeat(seatIndex: Int) {
        if (seatIndex == 0) return // Keep local host Seat 1
        synchronized(hostStateLock) {
            val remaining = _uiState.value.lobbySeats
                .filterNot { it.seatIndex == seatIndex }
                .mapIndexed { idx, seat -> seat.copy(seatIndex = idx) }
            _uiState.value = _uiState.value.copy(lobbySeats = remaining)
            bumpWebStateVersion()
        }
    }

    // ---- Local Embedded Web Host (Zero-Install Browser Players on Wi-Fi) ----

    private fun bumpWebStateVersion() {
        webHostCoordinator.bumpStateVersion()
    }

    private fun generateWebHostPin(): String {
        val code = java.security.SecureRandom().nextInt(10_000)
        return "%04d".format(code)
    }

    fun setWebHostRequirePin(requirePin: Boolean) {
        val current = _uiState.value
        val nextPin = when {
            !requirePin -> ""
            current.webHostJoinPin.isNotBlank() -> current.webHostJoinPin
            else -> generateWebHostPin()
        }
        _uiState.value = current.copy(
            webHostRequirePin = requirePin,
            webHostJoinPin = nextPin
        )
        bumpWebStateVersion()
    }

    fun regenerateWebHostPin() {
        val current = _uiState.value
        if (!current.webHostRequirePin) return
        _uiState.value = current.copy(webHostJoinPin = generateWebHostPin())
        bumpWebStateVersion()
    }

    fun startLocalWebHost() {
        val current = _uiState.value
        if (current.webHostRequirePin && current.webHostJoinPin.isBlank()) {
            _uiState.value = current.copy(webHostJoinPin = generateWebHostPin())
        }
        val wasmStatus = wasmBundleRepo.getStatus()
        val staticProvider = if (current.networkSettings.serveWasmWebApp && wasmStatus.isInstalled) {
            wasmBundleRepo::resolveStaticAsset
        } else {
            null
        }
        webHostCoordinator.start(
            bridge = createWebHostBridge(),
            onStopRequested = { stopLocalWebHost() },
            onLive = { urls, alreadyRunning ->
                val url = urls.firstOrNull().orEmpty()
                _uiState.value = _uiState.value.copy(
                    webHostRunning = true,
                    webHostUrls = urls,
                    webHostWasmAppUrls = if (staticProvider != null) _uiState.value.webHostWasmAppUrls else emptyList(),
                    webHostCertFingerprint = webHostCoordinator.certificateFingerprint,
                    wasmStandaloneHostRunning = false,
                    wasmHostUrls = emptyList(),
                    wasmHostCertFingerprint = null,
                    wasmBundleStatus = wasmStatus,
                    statusMessage = res().getString(
                        if (alreadyRunning) R.string.status_web_live else R.string.status_web_running,
                        url
                    )
                )
            },
            onError = { err ->
                _uiState.value = _uiState.value.copy(
                    webHostRunning = false,
                    webHostUrls = emptyList(),
                    webHostWasmAppUrls = emptyList(),
                    webHostCertFingerprint = null,
                    statusMessage = res().getString(R.string.status_web_error, err)
                )
            },
            onBackgroundHostingUnavailable = {
                postStatus(res().getString(R.string.status_web_background_unavailable))
            },
            onHttpsUnavailable = {
                postStatus(res().getString(R.string.status_web_https_unavailable))
            },
            staticAssetProvider = staticProvider,
            serveStaticAtRoot = false,
            onWasmAppLive = { urls ->
                _uiState.update { it.copy(webHostWasmAppUrls = urls) }
            }
        )
    }

    fun stopLocalWebHost() {
        webHostCoordinator.stop()
        synchronized(hostStateLock) {
            webTokenToPlayerId.clear()
        }
        _uiState.value = _uiState.value.copy(
            webHostRunning = false,
            webHostUrls = emptyList(),
            webHostWasmAppUrls = emptyList(),
            webHostCertFingerprint = null,
            wasmStandaloneHostRunning = false,
            wasmHostUrls = emptyList(),
            wasmHostCertFingerprint = null,
            statusMessage = res().getString(R.string.status_web_stopped)
        )
    }

    fun setServeWasmWebApp(enabled: Boolean) {
        if (!updateNetworkSettings(_uiState.value.networkSettings.copy(serveWasmWebApp = enabled))) {
            return
        }
        if (enabled) {
            val status = wasmBundleRepo.getStatus()
            _uiState.update { it.copy(wasmBundleStatus = status, wasmBundleError = null) }
            if (!status.isInstalled && !_uiState.value.wasmBundleDownloading) {
                downloadOrUpdateWasmBundle()
            }
        } else if (_uiState.value.wasmStandaloneHostRunning) {
            stopStandaloneWasmServer()
        }
    }

    fun downloadOrUpdateWasmBundle() {
        if (_uiState.value.wasmBundleDownloading) return
        _uiState.update {
            it.copy(
                wasmBundleDownloading = true,
                wasmBundleProgressText = res().getString(R.string.wasm_host_downloading_manifest),
                wasmBundleError = null
            )
        }
        wasmDownloadJob?.cancel()
        wasmDownloadJob = viewModelScope.launch(Dispatchers.IO) {
            val result = wasmBundleRepo.downloadOrUpdate { progress ->
                val text = if (progress.currentFile.isNotBlank()) {
                    res().getString(
                        R.string.wasm_host_downloading,
                        progress.completedFiles + 1,
                        progress.totalFiles,
                        progress.currentFile
                    )
                } else {
                    res().getString(R.string.wasm_host_downloading_manifest)
                }
                _uiState.update { it.copy(wasmBundleProgressText = text) }
            }
            result.fold(
                onSuccess = { status ->
                    val sizeText = formatBundleBytes(status.totalBytes)
                    _uiState.update {
                        it.copy(
                            wasmBundleStatus = status,
                            wasmBundleDownloading = false,
                            wasmBundleProgressText = null,
                            wasmBundleError = null,
                            statusMessage = res().getString(R.string.wasm_host_download_ok, sizeText)
                        )
                    }
                },
                onFailure = { err ->
                    val msg = err.message ?: "Download error"
                    val latestStatus = wasmBundleRepo.getStatus()
                    _uiState.update {
                        it.copy(
                            wasmBundleStatus = latestStatus,
                            wasmBundleDownloading = false,
                            wasmBundleProgressText = null,
                            wasmBundleError = msg,
                            statusMessage = res().getString(R.string.wasm_host_download_failed, msg)
                        )
                    }
                }
            )
        }
    }

    fun deleteWasmBundle() {
        wasmDownloadJob?.cancel()
        if (_uiState.value.wasmStandaloneHostRunning) {
            stopStandaloneWasmServer()
        }
        viewModelScope.launch(Dispatchers.IO) {
            wasmBundleRepo.deleteBundle()
            // Off the main thread: a plain copy could undo a setting changed while the files were deleted.
            _uiState.update {
                it.copy(
                    wasmBundleStatus = WasmBundleStatus(),
                    wasmBundleDownloading = false,
                    wasmBundleProgressText = null,
                    wasmBundleError = null,
                    statusMessage = res().getString(R.string.wasm_host_deleted)
                )
            }
        }
    }

    fun startStandaloneWasmServer() {
        val status = wasmBundleRepo.getStatus()
        if (!status.isInstalled) {
            _uiState.value = _uiState.value.copy(wasmBundleStatus = status)
            downloadOrUpdateWasmBundle()
            return
        }
        webHostCoordinator.start(
            bridge = createWebHostBridge(),
            onStopRequested = { stopStandaloneWasmServer() },
            onLive = { urls, alreadyRunning ->
                val url = urls.firstOrNull().orEmpty()
                _uiState.value = _uiState.value.copy(
                    webHostRunning = false,
                    webHostUrls = emptyList(),
                    webHostWasmAppUrls = emptyList(),
                    webHostCertFingerprint = null,
                    wasmStandaloneHostRunning = true,
                    wasmHostUrls = urls,
                    wasmHostCertFingerprint = webHostCoordinator.certificateFingerprint,
                    wasmBundleStatus = status,
                    statusMessage = res().getString(
                        if (alreadyRunning) R.string.status_web_live else R.string.status_web_running,
                        url
                    )
                )
            },
            onError = { err ->
                _uiState.value = _uiState.value.copy(
                    wasmStandaloneHostRunning = false,
                    wasmHostUrls = emptyList(),
                    wasmHostCertFingerprint = null,
                    statusMessage = res().getString(R.string.status_web_error, err)
                )
            },
            onBackgroundHostingUnavailable = {
                postStatus(res().getString(R.string.status_web_background_unavailable))
            },
            onHttpsUnavailable = {
                postStatus(res().getString(R.string.status_web_https_unavailable))
            },
            staticAssetProvider = wasmBundleRepo::resolveStaticAsset,
            serveStaticAtRoot = true
        )
    }

    fun stopStandaloneWasmServer() {
        webHostCoordinator.stop()
        _uiState.value = _uiState.value.copy(
            wasmStandaloneHostRunning = false,
            wasmHostUrls = emptyList(),
            wasmHostCertFingerprint = null,
            webHostRunning = false,
            webHostUrls = emptyList(),
            webHostWasmAppUrls = emptyList(),
            webHostCertFingerprint = null,
            statusMessage = res().getString(R.string.status_web_stopped)
        )
    }

    private fun formatBundleBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(java.util.Locale.US, "%.0f KB", kb)
        return String.format(java.util.Locale.US, "%.1f MB", kb / 1024.0)
    }

    private fun projectItemModeToWebMatchState(
        session: com.competitivewords.core.engine.ItemModeEngine.ItemModeSession
    ): MatchState {
        return MatchState(
            matchId = session.sessionId,
            ruleset = session.ruleset.copy(
                name = ItemModeSessionCodec.tagRoomRulesetName(session.ruleset.name)
            ),
            seats = session.seats,
            board = session.board,
            racks = session.racks,
            rackCounts = session.seats.associate { it.seatIndex to (session.racks[it.seatIndex]?.size ?: 0) },
            scores = session.scores,
            remainingBagCount = session.tileBag.size,
            activeSeatIndex = session.activeSeatIndex,
            turnNumber = session.turnNumber,
            consecutiveScorelessTurns = session.consecutiveScorelessTurns,
            status = if (session.isFinished) MatchStatus.FINISHED else MatchStatus.IN_PROGRESS,
            turnHistory = session.turnHistory,
            activeOverrides = session.ruleset.wordOverrides
        )
    }

    private fun isWebHostRunningItemMode(): Boolean {
        val s = _uiState.value
        val item = s.itemModeSession
        return item != null && s.itemModeConnectionMode == ConnectionMode.LOCAL_WEB_HOST
    }

    private fun isWebHostRunningGrowingBoard(): Boolean {
        val s = _uiState.value
        val gb = s.growingBoardSession
        return gb != null && !gb.hardModeDecay && s.growingBoardConnectionMode == ConnectionMode.LOCAL_WEB_HOST
    }

    private fun createWebHostBridge(): WebHostBridge = object : WebHostBridge {
        override fun currentStateVersion(): Long = webHostCoordinator.currentVersion

        override fun currentLobbySnapshot(): WebLobbySnapshot {
            val s = _uiState.value
            val variantRuleset = when (s.lobbyGameVariant) {
                LobbyGameVariant.ITEM_MODE -> buildLobbyItemRuleset(s)
                LobbyGameVariant.GROWING_BOARD -> buildLobbyGrowingRuleset(s)
                LobbyGameVariant.SHIFTY -> buildIsolatedShiftyRuleset(s)
                LobbyGameVariant.FREE_FOR_ALL -> com.competitivewords.core.engine.FreeForAllEngine.buildBalancedRuleset(
                    growingBoard = s.lobbyFfaBoardChoice == FfaBoardChoice.GROWING,
                    boardWidth = if (s.lobbyFfaBoardChoice == FfaBoardChoice.CLASSIC_15) 15 else 11,
                    multiplayer = true,
                    languageCodes = s.activeRuleset.languageCodes,
                    lexiconRefs = s.activeRuleset.lexiconRefs,
                    splitDigraphsInMixedLanguage = s.activeRuleset.splitDigraphsInMixedLanguage
                )
                else -> s.activeRuleset.copy(shiftyIntervalTurns = 0)
            }
            val displayRulesetName = when (s.lobbyGameVariant) {
                LobbyGameVariant.ITEM_MODE -> ItemModeSessionCodec.tagRoomRulesetName(variantRuleset.name)
                LobbyGameVariant.GROWING_BOARD -> GrowingBoardSessionCodec.tagRoomRulesetName(
                    variantRuleset.name,
                    s.lobbyGrowingBoardMode,
                    hardModeDecay = false
                )
                else -> variantRuleset.name
            }
            return WebLobbySnapshot(
                hostDisplayName = s.profile.displayName,
                rulesetName = displayRulesetName,
                boardWidth = variantRuleset.boardWidth,
                boardHeight = variantRuleset.boardHeight,
                topologyLabel = AppLocalization.topologyLabel(res(), variantRuleset.topology),
                seats = s.lobbySeats,
                hostLanguageCode = activeLangCode(),
                hostBoardTheme = s.accessibilitySettings.boardTheme.name,
                hostTileTheme = s.accessibilitySettings.tileTheme.name,
                allowReverseHorizontal = variantRuleset.allowReverseHorizontal,
                allowReverseVertical = variantRuleset.allowReverseVertical,
                doubleBidirectionalWords = variantRuleset.isBidirectionalDoubleEffective(),
                triplePalindromeWords = variantRuleset.isPalindromeTripleEffective()
            )
        }

        override fun currentMatchState(): MatchState? {
            if (isWebHostRunningItemMode()) {
                return _uiState.value.itemModeSession?.let { projectItemModeToWebMatchState(it) }
            }
            if (isWebHostRunningGrowingBoard()) {
                return _uiState.value.growingBoardSession?.let { projectGrowingBoardSessionToMatchState(it) }
            }
            // The host's own unfinished game is not theirs to see, and doesn't keep them out of the lobby.
            return _uiState.value.activeMatch?.takeIf { match -> match.seats.any { it.playerId.startsWith("web-") } }
        }

        override fun isSimultaneousTurnlessMode(): Boolean =
            isWebHostRunningItemMode() && (_uiState.value.itemModeSession?.isFrenzyActive == true)

        override fun currentAiCommentary(): AiCommentaryMessage? = latestWebCommentary

        override fun requiredJoinPin(): String? {
            val s = _uiState.value
            return if (s.webHostRequirePin && s.webHostJoinPin.isNotBlank()) s.webHostJoinPin else null
        }

        override fun invalidPinErrorMessage(): String = res().getString(R.string.web_pin_invalid)

        override fun joinBrowserPlayer(displayName: String, existingToken: String?): WebJoinResult {
            synchronized(hostStateLock) {
                val cleanName = Ruleset.sanitizeName(displayName).take(24).ifBlank { "Guest" }
                val match = currentMatchState()

                // 1. Reconnect existing browser token if still in match or lobby
                if (!existingToken.isNullOrBlank()) {
                    val existingPid = webTokenToPlayerId[existingToken]
                    if (existingPid != null) {
                        val inMatch = match?.seats?.firstOrNull { it.playerId == existingPid }
                        if (inMatch != null) {
                            return WebJoinResult(true, token = existingToken, seatIndex = inMatch.seatIndex, displayName = inMatch.displayName)
                        }
                        val inLobby = _uiState.value.lobbySeats.firstOrNull { it.playerId == existingPid }
                        if (inLobby != null) {
                            val renamed = _uiState.value.lobbySeats.map {
                                if (it.playerId == existingPid) it.copy(displayName = cleanName) else it
                            }
                            _uiState.value = _uiState.value.copy(lobbySeats = renamed)
                            bumpWebStateVersion()
                            return WebJoinResult(true, token = existingToken, seatIndex = inLobby.seatIndex, displayName = cleanName)
                        }
                    }
                }

                // 2. If match is already in progress, allow rejoining an existing web seat by name only when
                // no browser currently holds it.
                if (match != null && match.status != MatchStatus.FINISHED) {
                    val matchByName = match.seats.firstOrNull {
                        it.playerId.startsWith("web-") && it.displayName.equals(cleanName, ignoreCase = true)
                    }
                    if (matchByName != null) {
                        val seatCurrentlyClaimed = webTokenToPlayerId.values.any { it == matchByName.playerId }
                        // The Join PIN is shared by the whole room, so it can't prove ownership of a claimed seat.
                        // Only the seat's own token (handled above) may reconnect to it.
                        if (seatCurrentlyClaimed) {
                            return WebJoinResult(
                                false,
                                error = "That seat is already active in another browser session. Reopen the original tab to continue."
                            )
                        }
                        // Rotate token cleanly so any previous session for this seat is revoked.
                        webTokenToPlayerId.entries.removeIf { it.value == matchByName.playerId }
                        val newToken = UUID.randomUUID().toString()
                        webTokenToPlayerId[newToken] = matchByName.playerId
                        return WebJoinResult(true, token = newToken, seatIndex = matchByName.seatIndex, displayName = matchByName.displayName)
                    }
                    return WebJoinResult(false, error = "A match is already in progress. Ask the host to start a new game in the Lobby.")
                }

                // 3. Join open lobby slot (up to 4 seats total; if lobby only has Host + default AI and is full, still cap at 4)
                val seats = _uiState.value.lobbySeats
                if (seats.size >= 4) {
                    return WebJoinResult(false, error = "Lobby is full (4/4 players). Ask the host to free a seat.")
                }
                val newToken = UUID.randomUUID().toString()
                val playerId = "web-${newToken.take(8)}"
                webTokenToPlayerId[newToken] = playerId
                val newSeat = PlayerSeat(
                    seatIndex = seats.size,
                    playerId = playerId,
                    displayName = cleanName,
                    kind = PlayerKind.HUMAN
                )
                _uiState.value = _uiState.value.copy(
                    lobbySeats = seats + newSeat,
                    statusMessage = res().getString(R.string.status_web_player_joined, cleanName)
                )
                bumpWebStateVersion()
                return WebJoinResult(true, token = newToken, seatIndex = newSeat.seatIndex, displayName = cleanName)
            }
        }

        override fun resolveSeatForToken(token: String): Pair<Int, String>? {
            val pid = webTokenToPlayerId[token] ?: return null
            val activeSeats = when {
                isWebHostRunningItemMode() -> _uiState.value.itemModeSession?.seats
                isWebHostRunningGrowingBoard() -> _uiState.value.growingBoardSession?.seats
                else -> _uiState.value.activeMatch?.seats
            }
            val matchSeat = activeSeats?.firstOrNull { it.playerId == pid }
            if (matchSeat != null) return matchSeat.seatIndex to matchSeat.displayName
            val lobbySeat = _uiState.value.lobbySeats.firstOrNull { it.playerId == pid }
            if (lobbySeat != null) return lobbySeat.seatIndex to lobbySeat.displayName
            return null
        }

        override fun previewBrowserPlay(
            token: String,
            placements: List<TilePlacementInput>,
            chosenLoopStarts: Map<String, Int>
        ): MatchEngine.MovePreviewResult = previewBrowserPlay(token, placements, chosenLoopStarts, emptyList())

        override fun previewBrowserPlay(
            token: String,
            placements: List<TilePlacementInput>,
            chosenLoopStarts: Map<String, Int>,
            blankExchanges: List<BlankExchange>
        ): MatchEngine.MovePreviewResult {
            synchronized(hostStateLock) {
                if (isWebHostRunningItemMode()) {
                    val itemSession = _uiState.value.itemModeSession
                        ?: return MatchEngine.MovePreviewResult.Invalid("No active match")
                    val seat = resolveSeatForToken(token)?.first
                        ?: return MatchEngine.MovePreviewResult.Invalid("Not joined to this match")
                    val baseRack = itemSession.racks[seat].orEmpty()
                    val effRack = if (blankExchanges.isNotEmpty()) {
                        MatchEngine.applyBlankExchanges(itemSession.board, baseRack, blankExchanges)?.second ?: baseRack
                    } else {
                        baseRack
                    }
                    val drafts = placements.mapNotNull { p ->
                        val tile = effRack.firstOrNull { it.id == p.tileId } ?: return@mapNotNull null
                        DraftPlacement(p.coord, tile, p.assignedBlankSymbol)
                    }
                    return itemModeCoordinator.evaluatePreview(
                        session = itemSession,
                        drafts = drafts,
                        blankExchanges = blankExchanges,
                        seatIndex = seat
                    ) ?: MatchEngine.MovePreviewResult.Invalid("Place tiles to preview")
                }
                if (isWebHostRunningGrowingBoard()) {
                    val gbSession = _uiState.value.growingBoardSession
                        ?: return MatchEngine.MovePreviewResult.Invalid("No active match")
                    val seat = resolveSeatForToken(token)?.first
                        ?: return MatchEngine.MovePreviewResult.Invalid("Not joined to this match")
                    val baseRack = gbSession.racks[seat].orEmpty()
                    val effRack = if (blankExchanges.isNotEmpty()) {
                        MatchEngine.applyBlankExchanges(gbSession.sharedSlot().board, baseRack, blankExchanges)?.second ?: baseRack
                    } else {
                        baseRack
                    }
                    val drafts = placements.mapNotNull { p ->
                        val tile = effRack.firstOrNull { it.id == p.tileId } ?: return@mapNotNull null
                        DraftPlacement(p.coord, tile, p.assignedBlankSymbol)
                    }
                    return growingBoardCoordinator.evaluatePreview(
                        session = gbSession,
                        drafts = drafts,
                        blankExchanges = blankExchanges,
                        seatIndex = seat
                    ) ?: MatchEngine.MovePreviewResult.Invalid("Place tiles to preview")
                }
                val match = _uiState.value.activeMatch
                    ?: return MatchEngine.MovePreviewResult.Invalid("No active match")
                val lex = activeLexicon
                    ?: return MatchEngine.MovePreviewResult.Invalid("Dictionary not loaded")
                val seat = resolveSeatForToken(token)?.first
                    ?: return MatchEngine.MovePreviewResult.Invalid("Not joined to this match")
                val previewState = if (match.ruleset.mysteryBonusSquares) {
                    match.copy(board = AiPlayerEngine.maskUnrevealedMysteryBonuses(match.board))
                } else {
                    match
                }
                return MatchEngine.previewPlay(
                    state = previewState,
                    seatIndex = seat,
                    action = TurnAction.PlayWords(placements, chosenLoopStarts, blankExchanges),
                    lexicon = lex
                )
            }
        }

        override fun submitBrowserPlay(
            token: String,
            placements: List<TilePlacementInput>,
            chosenLoopStarts: Map<String, Int>
        ): WebActionResult = submitBrowserPlay(token, placements, chosenLoopStarts, emptyList())

        override fun submitBrowserPlay(
            token: String,
            placements: List<TilePlacementInput>,
            chosenLoopStarts: Map<String, Int>,
            blankExchanges: List<BlankExchange>
        ): WebActionResult {
            synchronized(hostStateLock) {
                if (isWebHostRunningItemMode()) {
                    val state = _uiState.value
                    val itemSession = state.itemModeSession ?: return WebActionResult(false, error = "No active match")
                    val seat = resolveSeatForToken(token)?.first ?: return WebActionResult(false, error = "Session not found")
                    if (!itemSession.isFrenzyActive && seat != itemSession.activeSeatIndex) {
                        return WebActionResult(false, error = "Wait for your turn")
                    }
                    val baseRack = itemSession.racks[seat].orEmpty()
                    val effRack = if (blankExchanges.isNotEmpty()) {
                        MatchEngine.applyBlankExchanges(itemSession.board, baseRack, blankExchanges)?.second ?: baseRack
                    } else {
                        baseRack
                    }
                    val drafts = placements.mapNotNull { p ->
                        val tile = effRack.firstOrNull { it.id == p.tileId } ?: return@mapNotNull null
                        DraftPlacement(p.coord, tile, p.assignedBlankSymbol)
                    }
                    val preview = itemModeCoordinator.evaluatePreview(itemSession, drafts, blankExchanges, seatIndex = seat)
                    if (preview !is MatchEngine.MovePreviewResult.Valid) {
                        val invalid = preview as? MatchEngine.MovePreviewResult.Invalid
                        return WebActionResult(
                            ok = false,
                            error = if (invalid != null) AppLocalization.invalidMoveMessage(res(), invalid) else res().getString(R.string.match_preview_loop),
                            invalidCode = invalid?.code,
                            invalidWords = invalid?.invalidWords.orEmpty()
                        )
                    }
                    val outcome = itemModeCoordinator.submitHumanPlay(
                        session = itemSession,
                        drafts = drafts,
                        blankExchanges = blankExchanges,
                        currentProgress = state.itemModeProgress,
                        localPlayerId = state.profile.publicKeyHex,
                        seatIndex = seat,
                        progressSeat = resolveItemModeProgressSeat(itemSession, state),
                        // A browser guest's words are theirs, not this device's player's.
                        creditActor = seat == resolveItemModeProgressSeat(itemSession, state)
                    ) ?: return WebActionResult(false, error = "Could not apply move")
                    applyItemModeOutcome(outcome, clearDrafts = false, playChime = true)
                    schedulePendingItemModeAiTurnsIfNeeded()
                    val lastRec = outcome.session.turnHistory.lastOrNull()
                    return WebActionResult(
                        ok = true,
                        scoreDelta = lastRec?.scoreDelta ?: preview.totalScore,
                        formedWords = lastRec?.formedWords?.map { it.word }?.ifEmpty { null }
                            ?: preview.formedWords.map { it.word }
                    )
                }
                if (isWebHostRunningGrowingBoard()) {
                    val gbSession = _uiState.value.growingBoardSession ?: return WebActionResult(false, error = "No active match")
                    val seat = resolveSeatForToken(token)?.first ?: return WebActionResult(false, error = "Session not found")
                    if (seat != gbSession.activeSeatIndex) return WebActionResult(false, error = "Wait for your turn")
                    return applyBrowserGrowingBoardPlayInternal(gbSession, seat, placements, blankExchanges)
                }
                val match = _uiState.value.activeMatch ?: return WebActionResult(false, error = "No active match")
                val lex = activeLexicon ?: return WebActionResult(false, error = "Dictionary not loaded")
                val seat = resolveSeatForToken(token)?.first ?: return WebActionResult(false, error = "Session not found")
                if (seat != match.activeSeatIndex) return WebActionResult(false, error = "Wait for your turn")
                val action = TurnAction.PlayWords(placements, chosenLoopStarts, blankExchanges)
                val preview = MatchEngine.previewPlay(match, seat, action, lex)
                if (preview !is MatchEngine.MovePreviewResult.Valid) {
                    val invalid = preview as? MatchEngine.MovePreviewResult.Invalid
                    return WebActionResult(
                        ok = false,
                        error = if (invalid != null) AppLocalization.invalidMoveMessage(res(), invalid) else res().getString(R.string.match_preview_loop),
                        invalidCode = invalid?.code,
                        invalidWords = invalid?.invalidWords.orEmpty()
                    )
                }
                val drawn = drawFromLocalBag(placements.size)
                val updated = MatchEngine.applyPlayWords(match, seat, action, lex, drawn)
                onLocalMatchUpdated(updated)
                return WebActionResult(
                    ok = true,
                    scoreDelta = preview.totalScore,
                    formedWords = preview.formedWords.map { it.word }
                )
            }
        }

        override fun submitBrowserSwap(token: String, tileIds: List<Int>): WebActionResult {
            synchronized(hostStateLock) {
                if (isWebHostRunningItemMode()) {
                    val itemSession = _uiState.value.itemModeSession ?: return WebActionResult(false, error = "No active match")
                    val seat = resolveSeatForToken(token)?.first ?: return WebActionResult(false, error = "Session not found")
                    if (seat != itemSession.activeSeatIndex) return WebActionResult(false, error = "Wait for your turn")
                    if (tileIds.isEmpty()) return WebActionResult(false, error = "Pick at least one tile to swap")
                    val outcome = itemModeCoordinator.submitHumanSwap(itemSession, tileIds, seatIndex = seat)
                        ?: return WebActionResult(false, error = "Cannot swap right now")
                    applyItemModeOutcome(outcome, clearDrafts = false)
                    schedulePendingItemModeAiTurnsIfNeeded()
                    return WebActionResult(ok = true)
                }
                if (isWebHostRunningGrowingBoard()) {
                    val gbSession = _uiState.value.growingBoardSession ?: return WebActionResult(false, error = "No active match")
                    val seat = resolveSeatForToken(token)?.first ?: return WebActionResult(false, error = "Session not found")
                    if (seat != gbSession.activeSeatIndex) return WebActionResult(false, error = "Wait for your turn")
                    return applyBrowserGrowingBoardSwapInternal(gbSession, seat, tileIds)
                }
                val match = _uiState.value.activeMatch ?: return WebActionResult(false, error = "No active match")
                val seat = resolveSeatForToken(token)?.first ?: return WebActionResult(false, error = "Session not found")
                if (seat != match.activeSeatIndex) return WebActionResult(false, error = "Wait for your turn")
                if (tileIds.isEmpty()) return WebActionResult(false, error = "Pick at least one tile to swap")
                // Checked before the bag changes: a repeated id would return one tile but draw two.
                if (tileIds.distinct().size != tileIds.size) {
                    return WebActionResult(false, error = "Each tile can be swapped only once")
                }
                val tilesNeeded = maxOf(match.ruleset.minBagSizeForSwap, tileIds.size)
                if (localBagTiles.size < tilesNeeded) {
                    return WebActionResult(false, error = res().getString(R.string.status_min_bag_for_swap, tilesNeeded))
                }
                val rack = match.racks[seat].orEmpty()
                if (tileIds.any { id -> rack.none { it.id == id } }) {
                    return WebActionResult(false, error = "Selected tiles are no longer on your rack")
                }
                val returned = rack.filter { it.id in tileIds }
                localBagTiles = ArrayDeque(shuffleBagAfterSwap(match, returned))
                val replacements = drawFromLocalBag(returned.size)
                val updated = MatchEngine.applyTileSwap(match, seat, tileIds, replacements)
                onLocalMatchUpdated(updated)
                return WebActionResult(ok = true)
            }
        }

        override fun submitBrowserPass(token: String): WebActionResult {
            synchronized(hostStateLock) {
                if (isWebHostRunningItemMode()) {
                    val state = _uiState.value
                    val itemSession = state.itemModeSession ?: return WebActionResult(false, error = "No active match")
                    val seat = resolveSeatForToken(token)?.first ?: return WebActionResult(false, error = "Session not found")
                    if (seat != itemSession.activeSeatIndex) return WebActionResult(false, error = "Wait for your turn")
                    val outcome = itemModeCoordinator.applyPass(
                        session = itemSession,
                        currentProgress = state.itemModeProgress,
                        localPlayerId = state.profile.publicKeyHex,
                        seatIndex = seat,
                        progressSeat = resolveItemModeProgressSeat(itemSession, state)
                    ) ?: return WebActionResult(false, error = "Could not pass turn")
                    applyItemModeOutcome(outcome, clearDrafts = false)
                    schedulePendingItemModeAiTurnsIfNeeded()
                    return WebActionResult(ok = true)
                }
                if (isWebHostRunningGrowingBoard()) {
                    return WebActionResult(false, error = "In Growing Board, play a word or swap tiles.")
                }
                val match = _uiState.value.activeMatch ?: return WebActionResult(false, error = "No active match")
                val seat = resolveSeatForToken(token)?.first ?: return WebActionResult(false, error = "Session not found")
                if (seat != match.activeSeatIndex) return WebActionResult(false, error = "Wait for your turn")
                val updated = MatchEngine.applyPass(match, seat)
                onLocalMatchUpdated(updated)
                return WebActionResult(ok = true)
            }
        }

        override fun submitBrowserResign(token: String): WebActionResult {
            synchronized(hostStateLock) {
                if (isWebHostRunningItemMode()) {
                    val state = _uiState.value
                    val itemSession = state.itemModeSession ?: return WebActionResult(false, error = "No active match")
                    if (itemSession.isFinished) return WebActionResult(false, error = "Match is already finished")
                    val outcome = itemModeCoordinator.finishSession(
                        session = itemSession,
                        currentProgress = state.itemModeProgress,
                        localPlayerId = state.profile.publicKeyHex,
                        progressSeat = resolveItemModeProgressSeat(itemSession, state)
                    )
                    applyItemModeOutcome(outcome, clearDrafts = true)
                    return WebActionResult(ok = true)
                }
                if (isWebHostRunningGrowingBoard()) {
                    val gbSession = _uiState.value.growingBoardSession ?: return WebActionResult(false, error = "No active match")
                    if (gbSession.isFinished) return WebActionResult(false, error = "Match is already finished")
                    val seat = resolveSeatForToken(token)?.first ?: return WebActionResult(false, error = "Session not found")
                    val outcome = growingBoardCoordinator.finishSession(
                        session = gbSession,
                        resigningSeatIndex = seat,
                        persistLocally = false
                    )
                    synchronized(gbStateLock) {
                        _uiState.value = _uiState.value.copy(
                            growingBoardSession = outcome.session,
                            growingBoardDrafts = emptyList(),
                            growingBoardBlankExchanges = emptyList(),
                            growingBoardPreview = null,
                            growingBoardBusy = false,
                            matchHistory = outcome.savedHistory ?: _uiState.value.matchHistory,
                            growingBoardStats = outcome.stats ?: _uiState.value.growingBoardStats
                        )
                    }
                    propagateGrowingBoardUpdate(outcome.session)
                    return WebActionResult(ok = true)
                }
                val match = _uiState.value.activeMatch ?: return WebActionResult(false, error = "No active match")
                if (match.status != MatchStatus.IN_PROGRESS) return WebActionResult(false, error = "Match is already finished")
                val seat = resolveSeatForToken(token)?.first ?: return WebActionResult(false, error = "Session not found")
                if (seat in match.resignedSeats) return WebActionResult(false, error = "Already resigned")
                val updated = MatchEngine.applyResign(match, seat)
                onLocalMatchUpdated(updated)
                return WebActionResult(ok = true)
            }
        }

        override fun submitBrowserChallenge(token: String): WebActionResult {
            synchronized(hostStateLock) {
                val seat = resolveSeatForToken(token)?.first ?: return WebActionResult(false, error = "Session not found")
                val (ok, msg) = resolveChallengeInternal(seat)
                return WebActionResult(ok = ok, error = if (ok) null else msg)
            }
        }

        override fun submitBrowserOverride(token: String, word: String, isBan: Boolean): WebActionResult {
            synchronized(hostStateLock) {
                val match = _uiState.value.activeMatch ?: return WebActionResult(false, error = "No active match")
                val lex = activeLexicon ?: return WebActionResult(false, error = "Dictionary not loaded")
                if (match.ruleset.overrideLock) return WebActionResult(false, error = res().getString(R.string.status_override_locked))
                val seat = resolveSeatForToken(token)?.first ?: return WebActionResult(false, error = "Session not found")
                if (word.length < 2) return WebActionResult(false, error = "Word must be at least 2 letters")
                val humanIds = match.seats.filter { it.kind == PlayerKind.HUMAN }.map { it.playerId }.toSet()
                val proposal = MatchEngine.OverrideProposal(
                    proposalId = UUID.randomUUID().toString(),
                    word = word,
                    isBan = isBan,
                    proposedByPlayerId = match.seats[seat].playerId,
                    approvals = humanIds
                )
                val updated = MatchEngine.applyApprovedWordOverride(match, proposal, lex)
                _uiState.value = _uiState.value.copy(
                    activeMatch = updated,
                    statusMessage = if (isBan) res().getString(R.string.status_word_banned, word)
                    else res().getString(R.string.status_word_added, word)
                )
                persistCurrentMatch(updated)
                bumpWebStateVersion()
                return WebActionResult(ok = true)
            }
        }

        override fun inspectPlayedTile(coord: Coord): PlayedTileInspection? {
            if (isWebHostRunningItemMode()) {
                val item = _uiState.value.itemModeSession ?: return null
                return TileInspector.inspectPlayedTile(projectItemModeToWebMatchState(item), coord)
            }
            if (isWebHostRunningGrowingBoard()) {
                val gb = _uiState.value.growingBoardSession ?: return null
                return TileInspector.inspectPlayedTile(projectGrowingBoardSessionToMatchState(gb), coord)
            }
            val match = _uiState.value.activeMatch ?: return null
            return TileInspector.inspectPlayedTile(match, coord)
        }
    }

    // ---- P2P Connection Controls ----

    fun startNearbyHost(forActiveMatch: Boolean = false) {
        val profile = _uiState.value.profile
        val transport = NearbyConnectionsTransport(
            context = getApplication(),
            localPeerId = profile.publicKeyHex,
            displayName = profile.displayName,
            localPrivateKeyHex = profile.privateKeyHex
        )
        nearbyTransport = transport
        attachP2pSession(transport, forActiveMatch)
        transport.startAdvertising { err -> postStatus(err) }
        postStatus(res().getString(R.string.status_nearby_advertising))
    }

    fun startNearbyDiscover(forActiveMatch: Boolean = false) {
        val profile = _uiState.value.profile
        val transport = NearbyConnectionsTransport(
            context = getApplication(),
            localPeerId = profile.publicKeyHex,
            displayName = profile.displayName,
            localPrivateKeyHex = profile.privateKeyHex
        )
        nearbyTransport = transport
        attachP2pSession(transport, forActiveMatch)
        transport.startDiscovery(
            onEndpointFound = { id, name ->
                val list = (_uiState.value.discoveredLocalLobbies + (id to name)).distinctBy { it.first }
                _uiState.value = _uiState.value.copy(discoveredLocalLobbies = list)
            },
            onError = { postStatus(it) }
        )
        postStatus(res().getString(R.string.status_nearby_scanning))
    }

    fun joinNearbyEndpoint(endpointId: String) {
        nearbyTransport?.requestConnection(endpointId) { postStatus(it) }
    }

    fun startLanHost(forActiveMatch: Boolean = false) {
        val profile = _uiState.value.profile
        val transport = LanSocketTransport(
            context = getApplication(),
            localPeerId = profile.publicKeyHex,
            displayName = profile.displayName,
            localPrivateKeyHex = profile.privateKeyHex
        )
        lanTransport = transport
        attachP2pSession(transport, forActiveMatch)
        transport.startHosting(
            onStarted = { port ->
                activeLanHostPort = port
                val ip = resolveLocalIpv4Address() ?: "127.0.0.1"
                _uiState.value = _uiState.value.copy(
                    activeLanHostDisplay = "$ip:$port",
                    statusMessage = res().getString(R.string.status_lan_hosting, port)
                )
            },
            onError = { postStatus(it) },
            onDiscoveryFailed = { port ->
                val ip = resolveLocalIpv4Address() ?: "127.0.0.1"
                postStatus(res().getString(R.string.lan_discovery_failed, "$ip:$port"))
            }
        )
    }

    fun connectToLanHost(host: String, port: Int, forActiveMatch: Boolean = false) {
        if (host.isBlank() || port !in 1..65535) return
        val profile = _uiState.value.profile
        lanTransport?.stopAll()
        val transport = LanSocketTransport(
            context = getApplication(),
            localPeerId = profile.publicKeyHex,
            displayName = profile.displayName,
            localPrivateKeyHex = profile.privateKeyHex
        )
        lanTransport = transport
        attachP2pSession(transport, forActiveMatch)
        transport.connectToHost(host, port) { postStatus(it) }
        postStatus(res().getString(R.string.status_lan_connecting, "$host:$port"))
    }

    fun startUsbDirectHost(
        port: Int = com.competitivewords.app.network.UsbDirectTransport.DEFAULT_USB_TCP_PORT,
        forActiveMatch: Boolean = false
    ) {
        val profile = _uiState.value.profile
        usbDirectTransport?.stop()
        val transport = com.competitivewords.app.network.UsbDirectTransport(
            context = getApplication(),
            localPeerId = profile.publicKeyHex,
            displayName = profile.displayName,
            localPrivateKeyHex = profile.privateKeyHex,
            onStatusUpdate = { msg ->
                _uiState.value = _uiState.value.copy(usbDirectStatus = msg, statusMessage = msg)
            }
        )
        usbDirectTransport = transport
        attachP2pSession(transport, forActiveMatch)
        val detectedIp = transport.detectUsbInterfaceIp() ?: resolveLocalIpv4Address().orEmpty()
        _uiState.value = _uiState.value.copy(usbDirectIp = detectedIp)
        runCatching { transport.startHost(port) }
            .onFailure { err ->
                val msg = err.message ?: "USB host error"
                _uiState.value = _uiState.value.copy(usbDirectStatus = msg, statusMessage = msg)
            }
    }

    fun joinUsbDirectHost(
        hostIp: String,
        port: Int = com.competitivewords.app.network.UsbDirectTransport.DEFAULT_USB_TCP_PORT,
        forActiveMatch: Boolean = false
    ) {
        if (hostIp.isBlank()) return
        val profile = _uiState.value.profile
        usbDirectTransport?.stop()
        val transport = com.competitivewords.app.network.UsbDirectTransport(
            context = getApplication(),
            localPeerId = profile.publicKeyHex,
            displayName = profile.displayName,
            localPrivateKeyHex = profile.privateKeyHex,
            onStatusUpdate = { msg ->
                _uiState.value = _uiState.value.copy(usbDirectStatus = msg, statusMessage = msg)
            }
        )
        usbDirectTransport = transport
        attachP2pSession(transport, forActiveMatch)
        transport.connectToHost(hostIp.trim(), port)
    }

    fun startInternetRoomCodeHost(forActiveMatch: Boolean = false) {
        val profile = _uiState.value.profile
        remoteTransport?.closeAll()
        val transport = RemoteRelayTransport(
            localPeerId = profile.publicKeyHex,
            settings = _uiState.value.networkSettings,
            localPrivateKeyHex = profile.privateKeyHex
        )
        remoteTransport = transport
        attachP2pSession(transport, forActiveMatch)
        transport.createRoomViaSignaling(
            onRoomCreated = { code ->
                _uiState.value = _uiState.value.copy(roomCode = code, statusMessage = res().getString(R.string.status_room_code, code))
            },
            onError = { postStatus(it) }
        )
    }

    fun joinInternetRoomCode(code: String, forActiveMatch: Boolean = false) {
        val profile = _uiState.value.profile
        // The room's creator needs the room's secret to come back to it after losing the connection.
        val hostToken = remoteTransport?.hostTokenFor(code)
        remoteTransport?.closeAll()
        val transport = RemoteRelayTransport(
            localPeerId = profile.publicKeyHex,
            settings = _uiState.value.networkSettings,
            localPrivateKeyHex = profile.privateKeyHex
        )
        remoteTransport = transport
        attachP2pSession(transport, forActiveMatch)
        transport.joinRoomViaSignaling(
            roomCode = code,
            hostToken = hostToken,
            onJoined = { joinedCode, peers ->
                _uiState.value = _uiState.value.copy(
                    roomCode = joinedCode,
                    statusMessage = res().getString(R.string.status_joined_room, joinedCode, peers.size)
                )
            },
            onError = { postStatus(it) }
        )
    }

    fun createZeroServerOffer() {
        val profile = _uiState.value.profile
        val transport = remoteTransport ?: RemoteRelayTransport(
            localPeerId = profile.publicKeyHex,
            settings = _uiState.value.networkSettings,
            localPrivateKeyHex = profile.privateKeyHex
        ).also {
            remoteTransport = it
            attachP2pSession(it, forActiveMatch = false)
        }
        transport.createZeroServerOfferToken("guest-1") { token ->
            _uiState.value = _uiState.value.copy(
                zeroServerInviteToken = token,
                statusMessage = res().getString(R.string.status_zero_invite_ready)
            )
        }
    }

    fun acceptZeroServerOffer(inviteToken: String) {
        val profile = _uiState.value.profile
        val transport = remoteTransport ?: RemoteRelayTransport(
            localPeerId = profile.publicKeyHex,
            settings = _uiState.value.networkSettings,
            localPrivateKeyHex = profile.privateKeyHex
        ).also {
            remoteTransport = it
            attachP2pSession(it, forActiveMatch = false)
        }
        runCatching {
            transport.acceptZeroServerOfferAndCreateAnswerToken(inviteToken) { answerToken, _ ->
                _uiState.value = _uiState.value.copy(
                    zeroServerAnswerToken = answerToken,
                    statusMessage = res().getString(R.string.status_zero_reply_ready)
                )
            }
        }.onFailure { postStatus(res().getString(R.string.status_invalid_invite, it.message.orEmpty())) }
    }

    fun completeZeroServerAnswer(answerToken: String) {
        runCatching {
            remoteTransport?.completeZeroServerHandshake("guest-1", answerToken)
            postStatus(res().getString(R.string.status_connecting_webrtc))
        }.onFailure { postStatus(res().getString(R.string.status_invalid_reply, it.message.orEmpty())) }
    }

    // ---- Firebase Cloud Online Multiplayer (delegated to FirebaseSessionCoordinator) ----

    fun clearFirebaseError() {
        _uiState.value = _uiState.value.copy(firebaseError = null)
    }

    fun createFirebaseRoom() {
        if (!firebaseCoordinator.isEnabled) return
        val state = _uiState.value
        val roomRuleset = when (state.lobbyGameVariant) {
            LobbyGameVariant.ITEM_MODE -> {
                val base = buildLobbyItemRuleset(state)
                base.copy(name = ItemModeSessionCodec.tagRoomRulesetName(base.name))
            }
            LobbyGameVariant.GROWING_BOARD -> {
                val base = buildLobbyGrowingRuleset(state)
                base.copy(
                    name = GrowingBoardSessionCodec.tagRoomRulesetName(
                        base.name,
                        state.lobbyGrowingBoardMode,
                        hardModeDecay = false
                    )
                )
            }
            LobbyGameVariant.SHIFTY -> buildIsolatedShiftyRuleset(state)
            else -> state.activeRuleset.copy(shiftyIntervalTurns = 0)
        }
        _uiState.value = state.copy(firebaseBusy = true, firebaseError = null)
        viewModelScope.launch {
            val result = firebaseCoordinator.createRoom(
                hostDisplayName = state.profile.displayName,
                hostPeerId = state.profile.publicKeyHex,
                ruleset = roomRuleset,
                maxPlayers = 4
            )
            result.onSuccess { room ->
                attachFirebaseRoom(room)
                _uiState.value = _uiState.value.copy(
                    connectionMode = ConnectionMode.FIREBASE_CLOUD,
                    roomCode = room.roomCode,
                    firebaseBusy = false,
                    firebaseError = null,
                    statusMessage = res().getString(R.string.fb_status_room_created, room.roomCode)
                )
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    firebaseBusy = false,
                    firebaseError = err.localizedMessage ?: "Could not create online room."
                )
            }
        }
    }

    fun joinFirebaseRoomByCode(rawCode: String) {
        if (!firebaseCoordinator.isEnabled) return
        val state = _uiState.value
        _uiState.value = state.copy(firebaseBusy = true, firebaseError = null)
        viewModelScope.launch {
            val result = firebaseCoordinator.joinRoomByCode(
                rawCode = rawCode,
                displayName = state.profile.displayName,
                peerId = state.profile.publicKeyHex
            )
            result.onSuccess { room ->
                attachFirebaseRoom(room)
                _uiState.value = _uiState.value.copy(
                    connectionMode = ConnectionMode.FIREBASE_CLOUD,
                    roomCode = room.roomCode,
                    firebaseBusy = false,
                    firebaseError = null,
                    statusMessage = res().getString(R.string.fb_status_room_joined, room.roomCode, room.members.size)
                )
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    firebaseBusy = false,
                    firebaseError = err.localizedMessage ?: "Could not join room."
                )
            }
        }
    }

    fun joinFirebaseRoomById(roomId: String) {
        if (!firebaseCoordinator.isEnabled) return
        val state = _uiState.value
        _uiState.value = state.copy(firebaseBusy = true, firebaseError = null)
        viewModelScope.launch {
            val result = firebaseCoordinator.joinRoomById(
                roomId = roomId,
                displayName = state.profile.displayName,
                peerId = state.profile.publicKeyHex
            )
            result.onSuccess { room ->
                attachFirebaseRoom(room)
                _uiState.value = _uiState.value.copy(
                    connectionMode = ConnectionMode.FIREBASE_CLOUD,
                    roomCode = room.roomCode,
                    firebaseBusy = false,
                    firebaseError = null,
                    statusMessage = res().getString(R.string.fb_status_room_joined, room.roomCode, room.members.size)
                )
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    firebaseBusy = false,
                    firebaseError = err.localizedMessage ?: "Could not join room."
                )
            }
        }
    }

    /**
     * Resumes an Async "Play at Your Own Pace" Firebase Cloud match directly from Home or Lobby,
     * even after app restarts or across devices signed into the same Google account.
     */
    fun resumeFirebaseCloudRoom(
        roomId: String,
        onReadyForMatch: () -> Unit,
        onOpenWaitingLobby: () -> Unit,
        onReadyForItemMode: () -> Unit = onReadyForMatch,
        onReadyForGrowingBoard: () -> Unit = onReadyForMatch,
        /** Called for a match that just started: stay in the lobby until its first snapshot is there. */
        onlyIfStarted: Boolean = false,
        /** Called with the reason when the room can't be opened, for screens that don't show [AppUiState.firebaseError]. */
        onFailed: (String) -> Unit = {}
    ) {
        if (!firebaseCoordinator.isEnabled) return
        val activeGbRoom = _uiState.value.growingBoardActiveFirebaseRoom
        val activeGbSession = _uiState.value.growingBoardSession
        if (activeGbRoom != null && activeGbRoom.id == roomId && activeGbSession != null &&
            activeGbRoom.matchId.isNotBlank() && activeGbSession.sessionId == activeGbRoom.matchId
        ) {
            _uiState.value = _uiState.value.copy(connectionMode = ConnectionMode.FIREBASE_CLOUD)
            reattachLostRoomObservers(roomId)
            onReadyForGrowingBoard()
            return
        }
        val activeItemRoom = _uiState.value.itemModeActiveFirebaseRoom
        val activeItemSession = _uiState.value.itemModeSession
        if (activeItemRoom != null && activeItemRoom.id == roomId && activeItemSession != null &&
            activeItemRoom.matchId.isNotBlank() && activeItemSession.sessionId == activeItemRoom.matchId
        ) {
            _uiState.value = _uiState.value.copy(connectionMode = ConnectionMode.FIREBASE_CLOUD)
            reattachLostRoomObservers(roomId)
            onReadyForItemMode()
            return
        }
        val activeRoom = _uiState.value.activeFirebaseRoom
        val activeMatch = _uiState.value.activeMatch
        if (activeRoom != null && activeRoom.id == roomId && activeMatch != null &&
            activeRoom.matchId.isNotBlank() && activeMatch.matchId == activeRoom.matchId
        ) {
            _uiState.value = _uiState.value.copy(connectionMode = ConnectionMode.FIREBASE_CLOUD)
            reattachLostRoomObservers(roomId)
            onReadyForMatch()
            return
        }
        _uiState.value = _uiState.value.copy(firebaseBusy = true, firebaseError = null)
        viewModelScope.launch {
            val loaded = firebaseCoordinator.loadRoomAndRawSnapshot(roomId)
            loaded.onSuccess { (room, snapDoc) ->
                val rawJson = snapDoc?.snapshotJson.orEmpty()
                if (onlyIfStarted && (rawJson.isBlank() || snapDoc?.matchId != room.matchId)) {
                    _uiState.value = _uiState.value.copy(firebaseBusy = false)
                    return@onSuccess
                }
                if (room.status == RoomStatus.WAITING || rawJson.isBlank()) {
                    attachFirebaseRoom(room)
                    _uiState.value = _uiState.value.copy(
                        connectionMode = ConnectionMode.FIREBASE_CLOUD,
                        firebaseBusy = false
                    )
                    onOpenWaitingLobby()
                    return@onSuccess
                }
                if (GrowingBoardSessionCodec.isGrowingBoardSnapshot(rawJson)) {
                    val decodedGb = runCatching {
                        GrowingBoardSessionCodec.decode(rawJson, _uiState.value.installedLexicons)
                    }.getOrNull()
                    if (decodedGb != null) {
                        applyAsyncCloudGrowingBoardRoomAndSnapshot(room, decodedGb)
                        attachAsyncCloudObservers(room.id)
                        _uiState.value = _uiState.value.copy(firebaseBusy = false, firebaseError = null)
                        onReadyForGrowingBoard()
                        return@onSuccess
                    }
                }
                if (ItemModeSessionCodec.isItemModeSnapshot(rawJson)) {
                    val decodedItem = runCatching { ItemModeSessionCodec.decode(rawJson) }.getOrNull()
                    if (decodedItem != null) {
                        applyAsyncCloudItemModeRoomAndSnapshot(room, decodedItem)
                        attachAsyncCloudObservers(room.id)
                        _uiState.value = _uiState.value.copy(firebaseBusy = false, firebaseError = null)
                        onReadyForItemMode()
                        return@onSuccess
                    }
                }
                val snapshot = runCatching {
                    LocalStorageRepository.decodeActiveMatchSnapshot(
                        org.json.JSONObject(rawJson),
                        allowFinished = true
                    )
                }.getOrNull()
                if (onlyIfStarted && snapshot != null && !hasLocalRack(room, snapshot.state)) {
                    // A host on an older version deals over the live link, which this phone is still setting up.
                    _uiState.value = _uiState.value.copy(firebaseBusy = false)
                    return@onSuccess
                }
                if (snapshot == null) {
                    attachFirebaseRoom(room)
                    _uiState.value = _uiState.value.copy(
                        connectionMode = ConnectionMode.FIREBASE_CLOUD,
                        firebaseBusy = false
                    )
                    onOpenWaitingLobby()
                    return@onSuccess
                }
                applyAsyncCloudRoomAndSnapshot(room, snapshot)
                attachAsyncCloudObservers(room.id)
                _uiState.value = _uiState.value.copy(firebaseBusy = false, firebaseError = null)
                recordRemotelyFinishedMatch(snapshot.state, room.id)
                onReadyForMatch()
            }.onFailure { err ->
                val reason = err.localizedMessage ?: "Could not resume cloud match."
                _uiState.value = _uiState.value.copy(firebaseBusy = false, firebaseError = reason)
                onFailed(reason)
            }
        }
    }

    private fun hydrateItemModeSessionLexicons(
        session: com.competitivewords.core.engine.ItemModeEngine.ItemModeSession
    ): com.competitivewords.core.engine.ItemModeEngine.ItemModeSession {
        val installed = _uiState.value.installedLexicons
        val langCodes = session.ruleset.languageCodes
        val matchingRefs = langCodes.flatMap { code ->
            installed.filter { it.languageCode.equals(code, ignoreCase = true) }
        }.distinctBy { it.id }.ifEmpty { installed.take(1) }
        val cleanName = ItemModeSessionCodec.stripRoomRulesetPrefix(session.ruleset.name)
        val hydratedRuleset = session.ruleset.copy(
            name = cleanName,
            lexiconRefs = matchingRefs
        )
        return session.copy(ruleset = hydratedRuleset)
    }

    private fun resolveCloudItemModeLocalSeat(
        room: MultiplayerRoomDoc,
        session: com.competitivewords.core.engine.ItemModeEngine.ItemModeSession
    ): Int {
        val localPeerId = _uiState.value.profile.publicKeyHex
        session.seats.firstOrNull { matchesLocalPlayerId(it.playerId, localPeerId) }?.let { return it.seatIndex }
        if (authenticatedUid.isNotBlank()) {
            val memberIdx = room.members.indexOfFirst { it.uid == authenticatedUid }
            if (memberIdx in session.seats.indices) {
                val memberPeerId = room.members[memberIdx].peerId
                session.seats.firstOrNull { it.playerId == memberPeerId }?.let { return it.seatIndex }
                return session.seats[memberIdx].seatIndex
            }
        }
        return session.humanSeatIndex()
    }

    private fun applyAsyncCloudItemModeRoomAndSnapshot(
        room: MultiplayerRoomDoc,
        rawSession: com.competitivewords.core.engine.ItemModeEngine.ItemModeSession
    ) {
        p2pSession = null
        val hydrated = hydrateItemModeSessionLexicons(rawSession)
        val localSeat = resolveCloudItemModeLocalSeat(room, hydrated)
        val seatsNow = room.members.mapIndexed { idx, member ->
            PlayerSeat(idx, member.peerId, member.displayName, PlayerKind.HUMAN)
        }
        synchronized(itemStateLock) {
            _uiState.value = _uiState.value.copy(
                connectionMode = ConnectionMode.FIREBASE_CLOUD,
                lobbyGameVariant = LobbyGameVariant.ITEM_MODE,
                lobbyItemModeEnabled = true,
                activeFirebaseRoom = room,
                itemModeActiveFirebaseRoom = room,
                roomCode = room.roomCode,
                activeRuleset = hydrated.ruleset,
                lobbySeats = seatsNow.ifEmpty { hydrated.seats },
                itemModeSession = hydrated,
                itemModeConnectionMode = ConnectionMode.FIREBASE_CLOUD,
                itemModeLocalSeatIndex = localSeat,
                itemModeHandoffSeatName = null,
                itemModeDrafts = emptyList(),
                itemModeBlankExchanges = emptyList(),
                itemModePreview = null,
                itemModeBusy = false
            )
        }
        recordRemotelyFinishedItemMode(hydrated)
    }

    private fun applyAsyncCloudRoomAndSnapshot(
        room: MultiplayerRoomDoc,
        snapshot: ActiveMatchSnapshot
    ) {
        p2pSession = null
        val match = snapshot.state
        val lex = soloModesCoordinator.buildCompositeLexicon(
            ruleset = match.ruleset,
            overrides = match.activeOverrides,
            installedLexicons = _uiState.value.installedLexicons
        )
        synchronized(hostStateLock) {
            activeLexicon = lex
            activeDailyIsoDate = null
            val restoredBag = snapshot.remainingBagTiles.ifEmpty {
                FirebaseSessionCoordinator.reconstructUnseenBagTiles(match)
            }
            localBagTiles = ArrayDeque(restoredBag)
            currentMatchInitialBag = snapshot.initialBagTiles
            val seatsNow = room.members.mapIndexed { idx, member ->
                PlayerSeat(idx, member.peerId, member.displayName, PlayerKind.HUMAN)
            }
            _uiState.value = _uiState.value.copy(
                connectionMode = ConnectionMode.FIREBASE_CLOUD,
                activeFirebaseRoom = room,
                roomCode = room.roomCode,
                activeRuleset = match.ruleset,
                lobbySeats = seatsNow.ifEmpty { match.seats },
                activeMatch = applyActiveRackSortIfNeeded(match),
                draftPlacements = emptyList(),
                draftBlankExchanges = emptyList(),
                livePreview = null,
                selectedCursor = _uiState.value.selectedCursor ?: match.board.startZone.squares().first(),
                handoffSeatName = null,
                aiCommentary = null,
                activeHint = null,
                hintLoading = false,
                isReplayingSameTiles = false,
                usedHintsInActiveMatch = match.matchId in _uiState.value.hintedMatchIds
            )
            if (isKeptInCloudRoom(match) && _uiState.value.savedMatches.any { it.state.matchId == match.matchId }) {
                removeSavedMatchSlot(match.matchId)
            }
        }
        // It may be my turn now, so my clock starts.
        ensureClockTickerRunning()
    }

    /** The room whose listener gave up; opening that room again reattaches its observers. */
    @Volatile
    private var lostRoomListenerId: String? = null

    /** Reattaches the observers of [roomId] if its room listener was lost. */
    private fun reattachLostRoomObservers(roomId: String) {
        if (lostRoomListenerId != roomId) return
        lostRoomListenerId = null
        attachAsyncCloudObservers(roomId)
    }

    /** The games loaded when a cloud room's updates last reached the screen; see [hasMovedOnFromCloudRoom]. */
    private data class GamesOnScreen(val standard: String?, val item: String?, val growing: String?)

    @Volatile
    private var gamesWhenRoomAttached = GamesOnScreen(null, null, null)

    private fun gamesOnScreen(): GamesOnScreen = _uiState.value.let {
        GamesOnScreen(it.activeMatch?.matchId, it.itemModeSession?.sessionId, it.growingBoardSession?.sessionId)
    }

    /**
     * True when the player has opened another game since the room's last update. The room must not take the
     * screen back; its card in My Rooms reopens it.
     */
    private fun hasMovedOnFromCloudRoom(): Boolean {
        val now = gamesOnScreen()
        val then = gamesWhenRoomAttached
        return (now.standard != null && now.standard != then.standard) ||
            (now.item != null && now.item != then.item) ||
            (now.growing != null && now.growing != then.growing)
    }

    private fun hasLocalRack(room: MultiplayerRoomDoc, match: MatchState): Boolean {
        val seat = FirebaseSessionCoordinator.resolveLocalSeatIndex(
            room, match, authenticatedUid, _uiState.value.profile.publicKeyHex
        ) ?: return false
        return match.status == MatchStatus.FINISHED || !match.racks[seat].isNullOrEmpty()
    }

    /**
     * Records a match whose last move was made on another device. Does nothing when it is unfinished or
     * already in the history.
     */
    private fun recordRemotelyFinishedMatch(match: MatchState, cloudRoomId: String?) {
        if (match.status != MatchStatus.FINISHED) return
        removeSavedMatchSlot(match.matchId)
        if (storage.loadHistory().any { it.matchId == match.matchId }) return
        storage.recordCompletedMatch(
            match, usedHints = match.matchId in _uiState.value.hintedMatchIds, cloudRoomId = cloudRoomId
        )
        refreshHistoryAndStats()
        recordMatchAchievements(match)
        syncCloudBackupNow(showStatus = false)
    }

    /** Like [recordRemotelyFinishedMatch], for the Item Mode game on screen. */
    private fun recordRemotelyFinishedItemMode(
        session: com.competitivewords.core.engine.ItemModeEngine.ItemModeSession
    ) {
        if (!session.isFinished || storage.loadHistory().any { it.matchId == session.sessionId }) return
        synchronized(itemStateLock) {
            val state = _uiState.value
            val outcome = itemModeCoordinator.recordRemotelyFinishedSession(
                session = session,
                currentProgress = state.itemModeProgress,
                localPlayerId = state.profile.publicKeyHex,
                progressSeat = resolveItemModeProgressSeat(session, state)
            )
            _uiState.value = state.copy(
                itemModeProgress = outcome.updatedProgress ?: state.itemModeProgress,
                itemModeNewlyUnlocked = (state.itemModeNewlyUnlocked + outcome.newlyUnlocked).distinct(),
                achievements = outcome.updatedAchievements ?: state.achievements,
                matchHistory = outcome.savedHistory ?: state.matchHistory
            )
            outcome.unsavedHistoryEntry?.let(::retryItemModeHistorySave)
        }
    }

    /** Like [recordRemotelyFinishedMatch], for a Growing Board game. */
    private fun recordRemotelyFinishedGrowingBoard(
        session: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession
    ) {
        if (!session.isFinished || storage.loadHistory().any { it.matchId == session.sessionId }) return
        val outcome = growingBoardCoordinator.persistComputedSession(session, persistLocally = false)
        synchronized(gbStateLock) {
            _uiState.value = _uiState.value.copy(
                matchHistory = outcome.savedHistory ?: _uiState.value.matchHistory,
                growingBoardStats = outcome.stats ?: _uiState.value.growingBoardStats
            )
        }
    }

    private fun attachAsyncCloudObservers(roomId: String) {
        lostRoomListenerId = null
        gamesWhenRoomAttached = gamesOnScreen()
        firebaseCoordinator.attachAsyncRoomObservers(
            roomId = roomId,
            onRoomListenerLost = {
                lostRoomListenerId = roomId
                postStatus(res().getString(R.string.cloud_room_connection_lost))
            },
            onRoomChanged = { updatedRoom ->
                if (updatedRoom != null) {
                    val isItemRoom = ItemModeSessionCodec.isItemModeRoomRuleset(updatedRoom.rulesetName)
                    val isGbRoom = GrowingBoardSessionCodec.isGrowingBoardRoomRuleset(updatedRoom.rulesetName)
                    _uiState.value = _uiState.value.copy(
                        activeFirebaseRoom = updatedRoom,
                        itemModeActiveFirebaseRoom = if (isItemRoom) updatedRoom else _uiState.value.itemModeActiveFirebaseRoom,
                        growingBoardActiveFirebaseRoom = if (isGbRoom) updatedRoom else _uiState.value.growingBoardActiveFirebaseRoom,
                        roomCode = updatedRoom.roomCode
                    )
                    startPromotedMatchIfEveryoneJoined(updatedRoom)
                }
            },
            onSnapshotReceived = { snapDoc ->
                if (hasMovedOnFromCloudRoom()) {
                    // Reopening the room reads this snapshot again.
                    lostRoomListenerId = roomId
                    if (snapDoc.status == MatchStatus.FINISHED.name) {
                        runCatching {
                            LocalStorageRepository.decodeActiveMatchSnapshot(
                                org.json.JSONObject(snapDoc.snapshotJson),
                                allowFinished = true
                            )
                        }.getOrNull()?.let { recordRemotelyFinishedMatch(it.state, roomId) }
                    }
                    return@attachAsyncRoomObservers
                }
                if (GrowingBoardSessionCodec.isGrowingBoardSnapshot(snapDoc.snapshotJson)) {
                    val decodedGb = runCatching {
                        GrowingBoardSessionCodec.decode(snapDoc.snapshotJson, _uiState.value.installedLexicons)
                    }.getOrNull() ?: return@attachAsyncRoomObservers
                    val curGb = _uiState.value.growingBoardSession
                    if (curGb != null && !GrowingBoardSessionCodec.isNewerThan(decodedGb, curGb)) {
                        return@attachAsyncRoomObservers
                    }
                    val room = _uiState.value.growingBoardActiveFirebaseRoom
                        ?: _uiState.value.activeFirebaseRoom
                        ?: return@attachAsyncRoomObservers
                    val prevGb = _uiState.value.growingBoardSession
                    applyAsyncCloudGrowingBoardRoomAndSnapshot(room, decodedGb)
                    gamesWhenRoomAttached = gamesOnScreen()
                    val hydratedNow = _uiState.value.growingBoardSession
                    if (hydratedNow != null &&
                        prevGb != null &&
                        hydratedNow.sessionId == prevGb.sessionId &&
                        hydratedNow.turnNumber > prevGb.turnNumber &&
                        isLocalGrowingBoardPlayersTurn(hydratedNow, _uiState.value) &&
                        sfxEnabled()
                    ) {
                        GameSoundEffects.playTurnReady()
                    }
                    return@attachAsyncRoomObservers
                }
                if (ItemModeSessionCodec.isItemModeSnapshot(snapDoc.snapshotJson)) {
                    val curItem = _uiState.value.itemModeSession
                    val curRev = curItem?.let { ItemModeSessionCodec.syncRevision(it) } ?: -1
                    val isNewerItem = curItem == null ||
                        snapDoc.matchId != curItem.sessionId ||
                        snapDoc.turnNumber > curRev ||
                        (snapDoc.status == MatchStatus.FINISHED.name && !curItem.isFinished)
                    if (!isNewerItem) return@attachAsyncRoomObservers

                    val decodedItem = runCatching {
                        ItemModeSessionCodec.decode(snapDoc.snapshotJson)
                    }.getOrNull() ?: return@attachAsyncRoomObservers
                    val room = _uiState.value.itemModeActiveFirebaseRoom
                        ?: _uiState.value.activeFirebaseRoom
                        ?: return@attachAsyncRoomObservers
                    val prevItem = _uiState.value.itemModeSession
                    applyAsyncCloudItemModeRoomAndSnapshot(room, decodedItem)
                    gamesWhenRoomAttached = gamesOnScreen()
                    val hydratedNow = _uiState.value.itemModeSession
                    if (hydratedNow != null &&
                        prevItem != null &&
                        hydratedNow.sessionId == prevItem.sessionId &&
                        ItemModeSessionCodec.syncRevision(hydratedNow) > ItemModeSessionCodec.syncRevision(prevItem) &&
                        isLocalItemModePlayersTurn(hydratedNow, _uiState.value) &&
                        sfxEnabled()
                    ) {
                        GameSoundEffects.playTurnReady()
                    }
                    return@attachAsyncRoomObservers
                }

                val currentMatch = _uiState.value.activeMatch
                val isNewerTurn = currentMatch == null ||
                    snapDoc.matchId != currentMatch.matchId ||
                    snapDoc.turnNumber > currentMatch.turnNumber ||
                    (snapDoc.status == MatchStatus.FINISHED.name && currentMatch.status != MatchStatus.FINISHED)
                if (!isNewerTurn) return@attachAsyncRoomObservers

                val decoded = runCatching {
                    LocalStorageRepository.decodeActiveMatchSnapshot(
                        org.json.JSONObject(snapDoc.snapshotJson),
                        allowFinished = true
                    )
                }.getOrNull() ?: return@attachAsyncRoomObservers

                val room = _uiState.value.activeFirebaseRoom ?: return@attachAsyncRoomObservers
                val prevMatch = _uiState.value.activeMatch
                applyAsyncCloudRoomAndSnapshot(room, decoded)
                gamesWhenRoomAttached = gamesOnScreen()
                if (prevMatch != null &&
                    decoded.state.matchId == prevMatch.matchId &&
                    decoded.state.turnNumber > prevMatch.turnNumber &&
                    isLocalHumansTurn(decoded.state) &&
                    sfxEnabled()
                ) {
                    GameSoundEffects.playTurnReady()
                }
                recordRemotelyFinishedMatch(decoded.state, room.id)
            },
            onReactionReceived = { event ->
                onCloudReactionReceived(event)
            }
        )
    }

    private fun onCloudReactionReceived(event: RoomReactionEvent) {
        _uiState.value = _uiState.value.copy(activeCloudReaction = event)
        if (sfxEnabled()) {
            GameSoundEffects.playTileTap()
        }
        reactionDismissJob?.cancel()
        reactionDismissJob = viewModelScope.launch {
            delay(4_500L)
            if (_uiState.value.activeCloudReaction?.id == event.id) {
                _uiState.value = _uiState.value.copy(activeCloudReaction = null)
            }
        }
    }

    fun sendCloudReaction(reactionId: QuickReactionId) {
        val room = _uiState.value.activeFirebaseRoom ?: return
        if (!firebaseCoordinator.isEnabled) return
        val profile = _uiState.value.profile
        val optimistic = RoomReactionEvent(
            id = "local_${System.currentTimeMillis()}",
            roomId = room.id,
            senderUid = authenticatedUid,
            senderName = profile.displayName,
            reactionId = reactionId,
            createdEpochMs = System.currentTimeMillis()
        )
        onCloudReactionReceived(optimistic)
        viewModelScope.launch {
            firebaseCoordinator.sendRoomReaction(
                room = room,
                senderPeerId = profile.publicKeyHex,
                senderName = profile.displayName,
                reactionId = reactionId
            )
        }
    }

    fun dismissCloudReaction() {
        reactionDismissJob?.cancel()
        _uiState.value = _uiState.value.copy(activeCloudReaction = null)
    }

    fun prepareForSignOut() {
        CloudTurnCheckScheduler.syncSchedule(getApplication(), enabled = false)
        turnNotificationManager.reset()
        firebaseCoordinator.prepareForSignOut()
        p2pSession = null
    }

    suspend fun deleteCloudAccountData(): Result<Unit> {
        prepareForSignOut()
        CloudTurnPush.forgetThisPhone(getApplication())
        val repo = firestoreRepo
            ?: return Result.failure(IllegalStateException("Not signed in."))
        val result = repo.deleteAllUserCloudData()
        if (result.isSuccess) {
            _uiState.value = _uiState.value.copy(
                activeFirebaseRoom = null,
                roomCode = null,
                firebaseError = null,
                cloudBackupLastSyncedEpochMs = null,
                cloudBackupError = null
            )
        }
        // On failure, cloud services stay stopped too: cleanup may already have removed some data, and a
        // restarted profile sync could recreate the profile while a retry is finishing the erasure.
        // They start again with the next app launch or sign-in.
        return result
    }

    fun leaveFirebaseRoom() {
        val room = _uiState.value.activeFirebaseRoom
        firebaseCoordinator.leaveRoom(room)
        p2pSession = null
        _uiState.value = _uiState.value.copy(
            activeFirebaseRoom = null,
            roomCode = null,
            firebaseError = null,
            lobbySeats = defaultLobbySeats(
                _uiState.value.profile,
                res(),
                _uiState.value.quickPlaySettings.aiTier,
                _uiState.value.quickPlaySettings.aiStyle
            ),
            statusMessage = res().getString(R.string.fb_status_room_left)
        )
    }

    fun startFirebaseOnlineMatch() {
        if (!firebaseCoordinator.isEnabled) return
        val room = _uiState.value.activeFirebaseRoom ?: return
        if (room.hostUid != authenticatedUid) return
        if (room.members.size !in 2..4) {
            postStatus(res().getString(R.string.fb_status_need_two_players))
            return
        }
        val currentUi = _uiState.value
        val rawRuleset = when (currentUi.lobbyGameVariant) {
            LobbyGameVariant.SHIFTY -> buildIsolatedShiftyRuleset(currentUi)
            LobbyGameVariant.ITEM_MODE -> buildLobbyItemRuleset(currentUi)
            LobbyGameVariant.GROWING_BOARD -> buildLobbyGrowingRuleset(currentUi)
            else -> currentUi.activeRuleset.copy(shiftyIntervalTurns = 0)
        }
        val resolvedRefs = rawRuleset.lexiconRefs.map { lexiconRepo.resolveRefWithChecksum(it) }
        val ruleset = rawRuleset.copy(
            name = GrowingBoardSessionCodec.stripRoomRulesetPrefix(
                ItemModeSessionCodec.stripRoomRulesetPrefix(rawRuleset.name)
            ),
            lexiconRefs = resolvedRefs
        )
        val seats = room.members.mapIndexed { idx, member ->
            PlayerSeat(
                seatIndex = idx,
                playerId = member.peerId,
                displayName = member.displayName,
                kind = PlayerKind.HUMAN
            )
        }

        // Growing Board (Non-Hard) Cloud Multiplayer: start authoritative GrowingBoardSession & sync via Cloud snapshots
        if (_uiState.value.lobbyGameVariant == LobbyGameVariant.GROWING_BOARD ||
            GrowingBoardSessionCodec.isGrowingBoardRoomRuleset(room.rulesetName)
        ) {
            val gbMode = if (GrowingBoardSessionCodec.isCoopGrowingBoardRoomRuleset(room.rulesetName) ||
                _uiState.value.lobbyGrowingBoardMode == com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COOPERATIVE
            ) {
                com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COOPERATIVE
            } else {
                com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COMPETITIVE
            }
            val newSessionId = "gb-${UUID.randomUUID().toString().take(8)}"
            val gbBase = com.competitivewords.core.engine.GrowingBoardEngine.buildBalancedRuleset(
                mode = gbMode,
                hardModeDecay = false,
                languageCodes = ruleset.languageCodes,
                lexiconRefs = ruleset.lexiconRefs,
                splitDigraphsInMixedLanguage = ruleset.splitDigraphsInMixedLanguage
            )
            val taggedRuleset = gbBase.copy(
                name = GrowingBoardSessionCodec.tagRoomRulesetName(gbBase.name, gbMode, hardModeDecay = false)
            )
            _uiState.value = _uiState.value.copy(firebaseBusy = true, firebaseError = null)
            viewModelScope.launch {
                val outcome = withContext(Dispatchers.Default) {
                    growingBoardCoordinator.startMultiplayerSession(
                        mode = gbMode,
                        baseRuleset = gbBase,
                        seats = seats,
                        showAllRacks = (gbMode == com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COOPERATIVE),
                        hardModeDecay = false,
                        sessionId = newSessionId
                    )
                }
                val startResult = firebaseCoordinator.startRoomMatch(room, newSessionId, taggedRuleset)
                startResult.onSuccess {
                    val liveRoom = room.copy(
                        status = RoomStatus.IN_PROGRESS,
                        matchId = newSessionId,
                        rulesetName = taggedRuleset.name
                    )
                    firebaseCoordinator.publishGrowingBoardCloudState(liveRoom, outcome.session)
                    applyAsyncCloudGrowingBoardRoomAndSnapshot(liveRoom, outcome.session)
                    attachAsyncCloudObservers(liveRoom.id)
                    _uiState.value = _uiState.value.copy(firebaseBusy = false, firebaseError = null)
                }.onFailure { err ->
                    _uiState.value = _uiState.value.copy(
                        firebaseBusy = false,
                        firebaseError = err.localizedMessage ?: "Could not start online match."
                    )
                }
            }
            return
        }

        // Item Mode Cloud Multiplayer: start authoritative ItemModeSession and sync via Cloud snapshots
        if (_uiState.value.lobbyItemModeEnabled || ItemModeSessionCodec.isItemModeRoomRuleset(room.rulesetName)) {
            val newSessionId = "item-${UUID.randomUUID().toString().take(8)}"
            val itemBase = buildLobbyItemRuleset(currentUi).copy(lexiconRefs = resolvedRefs)
            val taggedRuleset = itemBase.copy(name = ItemModeSessionCodec.tagRoomRulesetName(itemBase.name))
            _uiState.value = _uiState.value.copy(firebaseBusy = true, firebaseError = null)
            viewModelScope.launch {
                val outcome = withContext(Dispatchers.Default) {
                    itemModeCoordinator.startMultiplayerSession(
                        baseRuleset = itemBase,
                        seats = seats,
                        progress = _uiState.value.itemModeProgress,
                        sessionId = newSessionId
                    )
                }
                val startResult = firebaseCoordinator.startRoomMatch(room, newSessionId, taggedRuleset)
                startResult.onSuccess {
                    val liveRoom = room.copy(
                        status = RoomStatus.IN_PROGRESS,
                        matchId = newSessionId,
                        rulesetName = taggedRuleset.name
                    )
                    firebaseCoordinator.publishItemModeCloudState(liveRoom, outcome.session)
                    applyAsyncCloudItemModeRoomAndSnapshot(liveRoom, outcome.session)
                    attachAsyncCloudObservers(liveRoom.id)
                    _uiState.value = _uiState.value.copy(firebaseBusy = false, firebaseError = null)
                }.onFailure { err ->
                    _uiState.value = _uiState.value.copy(
                        firebaseBusy = false,
                        firebaseError = err.localizedMessage ?: "Could not start online match."
                    )
                }
            }
            return
        }

        // Like the other cloud games, the match lives in the room's snapshots, so anyone can close the app and
        // come back to it, and a guest who isn't in the lobby right now finds it in My Rooms.
        _uiState.value = _uiState.value.copy(firebaseBusy = true, firebaseError = null)
        viewModelScope.launch {
            val snapshot = withContext(Dispatchers.Default) {
                FirebaseSessionCoordinator.dealCloudMatch(room, UUID.randomUUID().toString(), ruleset)
            }
            firebaseCoordinator.startRoomMatch(room, snapshot.state.matchId, ruleset).onSuccess {
                val liveRoom = room.copy(
                    status = RoomStatus.IN_PROGRESS,
                    matchId = snapshot.state.matchId,
                    rulesetName = ruleset.name
                )
                firebaseCoordinator.publishCloudMatchState(
                    room = liveRoom,
                    state = snapshot.state,
                    remainingBagTiles = snapshot.remainingBagTiles,
                    initialBagTiles = snapshot.initialBagTiles
                )
                applyAsyncCloudRoomAndSnapshot(liveRoom, snapshot)
                attachAsyncCloudObservers(liveRoom.id)
                _uiState.value = _uiState.value.copy(firebaseBusy = false, firebaseError = null)
                ensureClockTickerRunning()
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    firebaseBusy = false,
                    firebaseError = err.localizedMessage ?: "Could not start online match."
                )
            }
        }
    }

    private fun attachFirebaseRoom(room: MultiplayerRoomDoc) {
        if (!firebaseCoordinator.isEnabled) return
        val mappedSeats = room.members.mapIndexed { idx, member ->
            PlayerSeat(
                seatIndex = idx,
                playerId = member.peerId,
                displayName = member.displayName,
                kind = PlayerKind.HUMAN
            )
        }
        val roomIsItemMode = ItemModeSessionCodec.isItemModeRoomRuleset(room.rulesetName)
        val roomIsGrowingBoard = GrowingBoardSessionCodec.isGrowingBoardRoomRuleset(room.rulesetName)
        val roomGbMode = if (GrowingBoardSessionCodec.isCoopGrowingBoardRoomRuleset(room.rulesetName)) {
            com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COOPERATIVE
        } else {
            com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COMPETITIVE
        }
        val nextVariant = when {
            roomIsGrowingBoard -> LobbyGameVariant.GROWING_BOARD
            roomIsItemMode -> LobbyGameVariant.ITEM_MODE
            else -> _uiState.value.lobbyGameVariant
        }
        _uiState.value = _uiState.value.copy(
            activeFirebaseRoom = room,
            itemModeActiveFirebaseRoom = if (roomIsItemMode) room else _uiState.value.itemModeActiveFirebaseRoom,
            growingBoardActiveFirebaseRoom = if (roomIsGrowingBoard) room else _uiState.value.growingBoardActiveFirebaseRoom,
            lobbyGameVariant = nextVariant,
            lobbyGrowingBoardMode = if (roomIsGrowingBoard) roomGbMode else _uiState.value.lobbyGrowingBoardMode,
            lobbyItemModeEnabled = (nextVariant == LobbyGameVariant.ITEM_MODE),
            roomCode = room.roomCode,
            lobbySeats = mappedSeats.ifEmpty { _uiState.value.lobbySeats }
        )

        val transport = firebaseCoordinator.attachLiveRoomTransport(
            room = room,
            localPeerId = _uiState.value.profile.publicKeyHex,
            onRoomUpdated = { updatedRoom, countChanged ->
                if (updatedRoom == null) {
                    p2pSession = null
                    _uiState.value = _uiState.value.copy(
                        activeFirebaseRoom = null,
                        itemModeActiveFirebaseRoom = null,
                        growingBoardActiveFirebaseRoom = null,
                        roomCode = null,
                        statusMessage = res().getString(R.string.fb_status_room_closed)
                    )
                } else {
                    val seatsNow = updatedRoom.members.mapIndexed { idx, member ->
                        PlayerSeat(
                            seatIndex = idx,
                            playerId = member.peerId,
                            displayName = member.displayName,
                            kind = PlayerKind.HUMAN
                        )
                    }
                    val updatedIsItem = ItemModeSessionCodec.isItemModeRoomRuleset(updatedRoom.rulesetName)
                    val updatedIsGb = GrowingBoardSessionCodec.isGrowingBoardRoomRuleset(updatedRoom.rulesetName)
                    val updatedVariant = when {
                        updatedIsGb -> LobbyGameVariant.GROWING_BOARD
                        updatedIsItem -> LobbyGameVariant.ITEM_MODE
                        else -> _uiState.value.lobbyGameVariant
                    }
                    _uiState.value = _uiState.value.copy(
                        activeFirebaseRoom = updatedRoom,
                        itemModeActiveFirebaseRoom = if (updatedIsItem) updatedRoom else _uiState.value.itemModeActiveFirebaseRoom,
                        growingBoardActiveFirebaseRoom = if (updatedIsGb) updatedRoom else _uiState.value.growingBoardActiveFirebaseRoom,
                        lobbyGameVariant = updatedVariant,
                        lobbyItemModeEnabled = (updatedVariant == LobbyGameVariant.ITEM_MODE),
                        roomCode = updatedRoom.roomCode,
                        lobbySeats = seatsNow.ifEmpty { _uiState.value.lobbySeats }
                    )
                    if (countChanged) {
                        p2pSession?.sendLobbyHello()
                    }
                    // If host started a Growing Board Cloud room, seamlessly pull snapshot & enter Growing Board!
                    if (updatedIsGb &&
                        updatedRoom.status == RoomStatus.IN_PROGRESS &&
                        updatedRoom.matchId.isNotBlank() &&
                        _uiState.value.growingBoardSession?.sessionId != updatedRoom.matchId
                    ) {
                        resumeFirebaseCloudRoom(
                            updatedRoom.id, onReadyForMatch = {}, onOpenWaitingLobby = {}, onlyIfStarted = true
                        )
                    }
                    // If host started an Item Mode Cloud room, seamlessly pull snapshot & enter Item Mode!
                    if (updatedIsItem &&
                        updatedRoom.status == RoomStatus.IN_PROGRESS &&
                        updatedRoom.matchId.isNotBlank() &&
                        _uiState.value.itemModeSession?.sessionId != updatedRoom.matchId
                    ) {
                        resumeFirebaseCloudRoom(
                            updatedRoom.id, onReadyForMatch = {}, onOpenWaitingLobby = {}, onlyIfStarted = true
                        )
                    }
                    // The host started the match, or another member started a rematch: open its snapshot, unless
                    // this player has started a different game since joining the room.
                    if (!updatedIsItem &&
                        !updatedIsGb &&
                        updatedRoom.status == RoomStatus.IN_PROGRESS &&
                        updatedRoom.matchId.isNotBlank() &&
                        updatedRoom.matchId != _uiState.value.activeMatch?.matchId &&
                        gamesOnScreen() == gamesWhenRoomAttached
                    ) {
                        resumeFirebaseCloudRoom(
                            updatedRoom.id, onReadyForMatch = {}, onOpenWaitingLobby = {}, onlyIfStarted = true
                        )
                    }
                }
            },
            onTransportError = { err ->
                _uiState.value = _uiState.value.copy(firebaseError = err)
            }
        ) ?: return
        gamesWhenRoomAttached = gamesOnScreen()
        // The cloud room is the match itself, not a switch of link for a game already loaded.
        // A live match on this phone keeps its session: opening a cloud room must not end it.
        if (!hasUnfinishedLiveSession()) attachP2pSession(transport, forActiveMatch = false)
        firebaseCoordinator.attachReactionObserver(room.id) { event ->
            onCloudReactionReceived(event)
        }
        p2pSession?.sendLobbyHello()
    }

    // A transport picked mid-match that hasn't reached a peer yet. The current link stays attached
    // until it connects, so a bad address or a failed host setup never drops a working connection.
    private var stagedLiveTransport: com.competitivewords.core.protocol.PeerTransport? = null

    /**
     * Connects [transport]. With [forActiveMatch], the games already in progress move to it; otherwise it
     * serves the lobby, and an unfinished game that happens to be loaded is left alone.
     */
    private fun attachP2pSession(
        transport: com.competitivewords.core.protocol.PeerTransport,
        forActiveMatch: Boolean
    ) {
        val state = _uiState.value
        val hasLiveMatch = hasUnfinishedLiveSession() ||
            (state.activeMatch != null && state.activeMatch.status != MatchStatus.FINISHED) ||
            (state.itemModeSession != null && !state.itemModeSession.isFinished) ||
            (state.growingBoardSession != null && !state.growingBoardSession.isFinished)
        if (forActiveMatch && hasLiveMatch && transport.connectedPeerIds().isEmpty()) {
            stagedLiveTransport = transport
            transport.setConnectionListener { _, connected ->
                if (!connected) return@setConnectionListener
                viewModelScope.launch(Dispatchers.Main) {
                    if (stagedLiveTransport !== transport) return@launch
                    stagedLiveTransport = null
                    attachP2pSessionNow(transport, forActiveMatch)
                }
            }
            return
        }
        stagedLiveTransport = null
        attachP2pSessionNow(transport, forActiveMatch)
    }

    /** A finished live match can't be replaced over its own session, so the next match needs a new one. */
    private fun hasUnfinishedLiveSession(): Boolean =
        p2pSession?.state?.let { it.status != MatchStatus.FINISHED } == true

    private fun attachP2pSessionNow(
        transport: com.competitivewords.core.protocol.PeerTransport,
        forActiveMatch: Boolean
    ) {
        val rawRuleset = _uiState.value.activeRuleset
        val resolvedRefs = rawRuleset.lexiconRefs.map { lexiconRepo.resolveRefWithChecksum(it) }
        val ruleset = rawRuleset.copy(lexiconRefs = resolvedRefs)
        if (ruleset != rawRuleset) {
            _uiState.value = _uiState.value.copy(activeRuleset = ruleset)
        }
        val lex = lexiconRepo.buildCompositeLexicon(
            ruleset.lexiconRefs.map { it.id },
            ruleset.splitDigraphsInMixedLanguage && ruleset.languageCodes.size > 1,
            ruleset.wordOverrides
        )
        val reliableTransport = com.competitivewords.core.protocol.ReliablePeerTransport(
            delegate = transport,
            encodePayload = com.competitivewords.app.network.WireCodec::encode,
            decodePayload = com.competitivewords.app.network.WireCodec::decode
        )

        // Case 1: Active live Mental Poker P2P match -> rebind transport seamlessly in-place!
        val existingP2p = p2pSession
        if (forActiveMatch && existingP2p != null && hasUnfinishedLiveSession()) {
            reliableWrapper?.shutdown()
            reliableWrapper = reliableTransport
            existingP2p.rebindTransport(reliableTransport)
            return
        }

        // Case 2: Active local / cloud / turn-transfer match (Standard, Shifty, Item Mode, OR Growing Board) -> attach live TurnStateSync relay!
        val currentMatch = _uiState.value.activeMatch
        val currentItemSession = _uiState.value.itemModeSession
        val currentGbSession = _uiState.value.growingBoardSession
        val hasActiveStandard = currentMatch != null && currentMatch.status != MatchStatus.FINISHED
        val hasActiveItem = currentItemSession != null && !currentItemSession.isFinished
        val hasActiveGb = currentGbSession != null && !currentGbSession.isFinished
        if (forActiveMatch && (hasActiveStandard || hasActiveItem || hasActiveGb)) {
            activeLexicon = lex
            liveTurnRelayTransport?.shutdown()
            liveTurnRelayTransport = reliableTransport
            reliableTransport.setMessageListener { _, msg ->
                if (msg is com.competitivewords.core.protocol.PeerMessage.TurnStateSync) {
                    viewModelScope.launch(Dispatchers.Main) {
                        if (ItemModeSessionCodec.isItemTurnCode(msg.encodedTurnCode)) {
                            applyIncomingItemModeTurnCode(msg.encodedTurnCode, _uiState.value.connectionMode)
                            return@launch
                        }
                        if (GrowingBoardSessionCodec.isGrowingBoardTurnCode(msg.encodedTurnCode)) {
                            applyIncomingGrowingBoardTurnCode(msg.encodedTurnCode, _uiState.value.connectionMode)
                            return@launch
                        }
                        val active = _uiState.value.activeMatch
                        if (active == null || msg.turnNumber > active.turnNumber || msg.matchId != active.matchId) {
                            val decoded = runCatching {
                                com.competitivewords.core.util.MessageTurnCodec.decode(msg.encodedTurnCode)
                            }.getOrNull()
                            if (decoded != null) {
                                applyDecodedTurnPacket(decoded, _uiState.value.connectionMode)
                            }
                        }
                    }
                }
            }
            reliableTransport.setConnectionListener { _, connected ->
                if (connected) {
                    when {
                        _uiState.value.itemModeSession != null && !_uiState.value.itemModeSession!!.isFinished ->
                            broadcastLiveItemModeSync()
                        _uiState.value.growingBoardSession != null && !_uiState.value.growingBoardSession!!.isFinished ->
                            broadcastLiveGrowingBoardSync()
                        else -> broadcastLiveTurnStateSync()
                    }
                }
            }
            when {
                hasActiveItem -> broadcastLiveItemModeSync()
                hasActiveGb -> broadcastLiveGrowingBoardSync()
                else -> broadcastLiveTurnStateSync()
            }
            return
        }

        // Case 3: Lobby setup -> create a fresh P2pMatchSession (also relays Item Mode & Growing Board TurnStateSync!)
        liveTurnRelayTransport?.shutdown()
        liveTurnRelayTransport = null
        reliableWrapper?.shutdown()
        reliableWrapper = reliableTransport
        if (hasUnfinishedLiveSession() && liveSessionFor(currentMatch) != null) {
            // Without its session a live match has no tiles to draw, so it can't stay on screen. Reconnecting to
            // it goes through the match's own connection dialog, which takes the first case above.
            _uiState.value = _uiState.value.copy(activeMatch = null, draftPlacements = emptyList(), livePreview = null)
        }
        // An unfinished game stays playable in the lobby, so it keeps its own dictionary until a match starts.
        if (_uiState.value.activeMatch?.status in setOf(null, MatchStatus.FINISHED)) activeLexicon = lex
        val session = P2pMatchSession(
            profile = _uiState.value.profile,
            transport = reliableTransport,
            lexicon = lex,
            localLexiconChecksums = lexiconRepo.installedChecksums(),
            // The host can change the rules after the phones connect, and a guest learns them only now.
            lexiconFor = { rules ->
                lexiconRepo.buildCompositeLexicon(
                    rules.lexiconRefs.map { it.id },
                    rules.splitDigraphsInMixedLanguage && rules.languageCodes.size > 1,
                    rules.wordOverrides
                )
            }
        )
        session.setTurnStateSyncListener { _, msg ->
            if (ItemModeSessionCodec.isItemTurnCode(msg.encodedTurnCode)) {
                viewModelScope.launch(Dispatchers.Main) {
                    applyIncomingItemModeTurnCode(msg.encodedTurnCode, _uiState.value.connectionMode)
                }
            } else if (GrowingBoardSessionCodec.isGrowingBoardTurnCode(msg.encodedTurnCode)) {
                viewModelScope.launch(Dispatchers.Main) {
                    applyIncomingGrowingBoardTurnCode(msg.encodedTurnCode, _uiState.value.connectionMode)
                }
            }
        }
        session.setTileBagViolationListener {
            viewModelScope.launch(Dispatchers.Main) {
                postStatus(res().getString(R.string.status_p2p_tile_bag_tampered))
            }
        }
        session.setChallengeListener { result ->
            viewModelScope.launch(Dispatchers.Main) { announceLiveChallenge(session, result) }
        }
        session.setOutdatedPeerListener {
            viewModelScope.launch(Dispatchers.Main) {
                postStatus(res().getString(R.string.lobby_live_update_needed))
            }
        }
        session.setPeersListener { peers ->
            viewModelScope.launch(Dispatchers.Main) { if (p2pSession === session) showLivePeers(peers) }
        }
        var shownMatchId: String? = null
        session.addStateListener { updated ->
            if (updated.matchId != shownMatchId) {
                shownMatchId = updated.matchId
                showNewLiveMatch(updated, session.lexicon)
            }
            val prev = _uiState.value.activeMatch
            val nextCommentary = maybeGenerateAiCommentary(prev, updated)
                ?: if (updated.status == MatchStatus.FINISHED) null else _uiState.value.aiCommentary
            _uiState.value = _uiState.value.copy(
                activeMatch = applyActiveRackSortIfNeeded(updated),
                pendingOverrideProposals = session.activeOverrideProposals.values.toList(),
                aiCommentary = nextCommentary,
                selectedCursor = _uiState.value.selectedCursor ?: updated.board.startZone.squares().first()
            )
            if (updated.status == MatchStatus.FINISHED) {
                val fbRoom = _uiState.value.activeFirebaseRoom?.takeIf { it.matchId == updated.matchId }
                storage.recordCompletedMatch(updated, cloudRoomId = fbRoom?.id, cheatProof = true)
                refreshHistoryAndStats()
                recordMatchAchievements(updated)
                syncCloudBackupNow(showStatus = false)
                if (prev?.matchId != updated.matchId || prev.status != MatchStatus.FINISHED) {
                    viewModelScope.launch(Dispatchers.Main) {
                        if (p2pSession === session) {
                            playedLiveGame = true
                            seatLiveLobby(updated.seats)
                        }
                    }
                }
            }
        }
        p2pSession = session
        showLivePeers(session.connectedPeers())
        session.sendLobbyHello()
    }

    private fun showLivePeers(peers: Map<String, String>) {
        _uiState.value = _uiState.value.copy(liveLobbyPeers = peers)
        // Nobody is left for the game that was being set up.
        if (peers.isEmpty() && _uiState.value.statusMessage == res().getString(R.string.live_lobby_starting)) {
            postStatus(res().getString(R.string.lobby_live_connect_everyone))
        }
        if (playedLiveGame) seatLiveLobby(_uiState.value.lobbySeats)
    }

    /** Seats this phone first and everyone still connected after it, starting from the last game's [seats]. */
    private fun seatLiveLobby(seats: List<PlayerSeat>) {
        val state = _uiState.value
        if (!state.connectionMode.isLiveLink) return
        val myId = state.profile.publicKeyHex
        val next = seatsForNextLiveGame(seats.sortedBy { it.playerId != myId }, myId, state.profile.displayName, state.liveLobbyPeers)
        updateLobbySeats(next)
    }

    /**
     * Whether the players of a finished game played in [mode] are still together, so there is a lobby to go
     * back to. Cloud rooms aren't included: Rematch already keeps their players and rules.
     */
    fun canReturnToLobby(mode: ConnectionMode): Boolean {
        val state = _uiState.value
        return when {
            mode.isLiveLink -> p2pSession != null && liveTurnRelayTransport == null
            mode == ConnectionMode.LOCAL_WEB_HOST ->
                state.webHostRunning && state.lobbySeats.any { it.playerId.startsWith("web-") }
            else -> false
        }
    }

    fun canReturnToLobby(match: MatchState): Boolean {
        val mode = _uiState.value.connectionMode
        val playedWithGroup = if (mode.isLiveLink) {
            match.matchId == _uiState.value.liveP2pMatchId
        } else {
            match.seats.any { it.playerId.startsWith("web-") }
        }
        return match.status == MatchStatus.FINISHED && playedWithGroup && canReturnToLobby(mode)
    }

    /** Puts the players of the game that just finished in [mode] back in the lobby, ready for the next one. */
    fun returnToLobby(mode: ConnectionMode = _uiState.value.connectionMode) {
        _uiState.value = _uiState.value.copy(connectionMode = mode, statusMessage = null)
        val item = _uiState.value.itemModeSession?.takeIf { it.isFinished && _uiState.value.itemModeConnectionMode == mode }
        val growing = _uiState.value.growingBoardSession
            ?.takeIf { it.isFinished && !it.hardModeDecay && _uiState.value.growingBoardConnectionMode == mode }
        // A finished game left loaded would keep browser players on its board instead of in the lobby.
        if (item != null) exitItemModeSession()
        if (growing != null) clearGrowingBoardSession()
        if (mode == ConnectionMode.LOCAL_WEB_HOST) {
            synchronized(hostStateLock) {
                if (_uiState.value.activeMatch?.status == MatchStatus.FINISHED) {
                    _uiState.value = _uiState.value.copy(activeMatch = null)
                }
            }
            bumpWebStateVersion()
        } else if (p2pSession != null) {
            playedLiveGame = true
            seatLiveLobby(item?.seats ?: growing?.seats ?: _uiState.value.lobbySeats)
        }
    }

    /** Leaves the group: the others see this player go, and their next game no longer opens here. */
    fun leaveLiveLobby() {
        p2pSession = null
        if (liveTurnRelayTransport == null) {
            nearbyTransport?.stopAll()
            lanTransport?.stopAll()
            usbDirectTransport?.stop()
            remoteTransport?.closeAll()
            nearbyTransport = null
            lanTransport = null
            usbDirectTransport = null
            remoteTransport = null
        }
        reliableWrapper?.shutdown()
        reliableWrapper = null
        _uiState.value = _uiState.value.copy(activeLanHostDisplay = "", discoveredLocalLobbies = emptyList())
        seatLiveLobby(_uiState.value.lobbySeats)
    }

    /** A player who starts a game of their own has left the group, whose next game would take the screen over. */
    private fun leaveLiveLobbyForOwnGame() {
        if (playedLiveGame && !hasUnfinishedLiveSession()) leaveLiveLobby()
    }

    /** Says on every phone how a challenge in a live match turned out. */
    private fun announceLiveChallenge(session: P2pMatchSession, result: P2pMatchSession.ChallengeResult) {
        val match = _uiState.value.activeMatch ?: return
        if (match.matchId != result.matchId || liveSessionFor(match) !== session) return
        fun nameOf(seatIndex: Int) = match.seats.getOrNull(seatIndex)?.displayName ?: "Player"
        val challengerIsLocal = match.seats.getOrNull(result.challengerSeatIndex)?.playerId == session.profile.publicKeyHex
        if (sfxEnabled()) {
            if (result.upheld) GameSoundEffects.playWordScored(false) else GameSoundEffects.playInvalidMove()
        }
        postStatus(
            when {
                result.upheld -> res().getString(R.string.status_challenge_upheld, result.invalidWords.joinToString(", "))
                match.ruleset.challengePolicy == ChallengePolicy.FIVE_POINT_PENALTY ->
                    res().getString(R.string.status_challenge_failed_pts, nameOf(result.moverSeatIndex))
                challengerIsLocal -> res().getString(R.string.status_challenge_failed_turn)
                else -> res().getString(R.string.status_challenge_failed_other, nameOf(result.challengerSeatIndex))
            }
        )
    }

    /** Clears what the screen kept from an earlier game before a live match takes it over. */
    private fun showNewLiveMatch(match: MatchState, lexicon: CompositeLexicon) {
        synchronized(hostStateLock) {
            activeLexicon = lexicon
            activeDailyIsoDate = null
            localBagTiles = ArrayDeque()
            currentMatchInitialBag = emptyList()
            recentCommentaryIds.clear()
            soloHumanTurnSnapshots.clear()
            _uiState.value = _uiState.value.copy(
                activeMatch = match,
                liveP2pMatchId = match.matchId,
                statusMessage = null,
                draftPlacements = emptyList(),
                draftBlankExchanges = emptyList(),
                livePreview = null,
                selectedCursor = match.board.startZone.squares().first(),
                pendingBlankCoord = null,
                pendingAmbiguousLoop = null,
                handoffSeatName = null,
                inspectedTile = null,
                aiCommentary = null,
                hintLoading = false,
                activeHint = null,
                coachingLoading = false,
                missedPlayCoaching = null,
                coachingEvaluatedMatchId = null,
                isReplayingSameTiles = false,
                usedHintsInActiveMatch = false
            )
        }
    }

    /**
     * Starts the lobby's Standard or Shifty match. Returns true when it is ready on this phone; a live match
     * between phones takes a moment to set up, and [AppUiState.liveP2pMatchId] announces it on each of them.
     */
    fun startLobbyMatch(): Boolean {
        val mode = _uiState.value.connectionMode
        if (mode != ConnectionMode.LAN_WIFI && mode != ConnectionMode.NEARBY_OFFLINE &&
            mode != ConnectionMode.USB_DIRECT && mode != ConnectionMode.INTERNET_WEBRTC
        ) {
            startLocalMatch()
            return true
        }
        startLiveLobbyMatch()
        return false
    }

    private fun startLiveLobbyMatch() {
        val state = _uiState.value
        val session = p2pSession?.takeIf { it.state == null || it.isMatchOver }
        val seats = session?.let {
            seatConnectedPhones(state.lobbySeats, state.profile.publicKeyHex, it.connectedPeers())
        }
        if (session == null || seats == null) {
            postStatus(res().getString(R.string.lobby_live_connect_everyone))
            return
        }
        val baseRuleset = when (state.lobbyGameVariant) {
            LobbyGameVariant.SHIFTY -> buildIsolatedShiftyRuleset(state)
            else -> state.activeRuleset.copy(shiftyIntervalTurns = 0)
        }
        startLiveMatch(session, seats, baseRuleset)
    }

    private fun startLiveMatch(session: P2pMatchSession, seats: List<PlayerSeat>, baseRuleset: Ruleset) {
        val ruleset = Ruleset.withBagForSeats(baseRuleset, seats.size).copy(
            lexiconRefs = baseRuleset.lexiconRefs.map { lexiconRepo.resolveRefWithChecksum(it) }
        )
        val playerIds = seats.map { it.playerId }
        if (session.verifyLexiconChecksums(ruleset, playerIds).isNotEmpty()) {
            session.sendLobbyHello()
            postStatus(res().getString(R.string.fb_status_syncing_lexicons))
            return
        }
        if (session.peersTooOldFor(ruleset, playerIds).isNotEmpty()) {
            postStatus(res().getString(R.string.lobby_live_update_needed))
            return
        }
        if (session.peersNeedingReconnect(playerIds).isNotEmpty()) {
            postStatus(res().getString(R.string.live_lobby_reconnect_needed))
            return
        }
        postStatus(res().getString(R.string.live_lobby_starting))
        viewModelScope.launch(Dispatchers.Default) {
            // Pressed twice, or another player was first: that match is already on its way.
            if (session.isSettingUpMatch) return@launch
            runCatching { session.startMatchAsLobbyCreator(UUID.randomUUID().toString(), ruleset, seats) }
                .onFailure { postStatus(it.message ?: it.javaClass.simpleName) }
        }
    }

    // ---- Customizable Quick Play Defaults (Issue #53) ----

    fun updateQuickPlaySettings(settings: QuickPlaySettings) {
        val sanitized = settings.copy(
            aiTier = settings.aiTier.coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL),
            opponentCount = settings.opponentCount.coerceIn(1, 3)
        )
        storage.saveQuickPlaySettings(sanitized)
        val profile = _uiState.value.profile
        val label = AppLocalization.computerSeatName(res(), sanitized.aiTier)
        val existing = _uiState.value.lobbySeats
        val updatedSeats = if (existing.any { it.kind == PlayerKind.AI }) {
            existing.map { seat ->
                if (seat.kind == PlayerKind.AI) {
                    seat.copy(
                        playerId = "ai-tier-${sanitized.aiTier}",
                        displayName = label,
                        aiTier = sanitized.aiTier,
                        aiStyle = sanitized.aiStyle
                    )
                } else seat
            }
        } else {
            defaultLobbySeats(profile, res(), sanitized.aiTier, sanitized.aiStyle)
        }
        _uiState.value = _uiState.value.copy(
            quickPlaySettings = sanitized,
            lobbySeats = updatedSeats
        )
    }

    fun resetQuickPlaySettings() {
        val defaults = storage.resetQuickPlaySettings()
        updateQuickPlaySettings(defaults)
    }

    fun resolveQuickPlayRuleset(settings: QuickPlaySettings = _uiState.value.quickPlaySettings): Ruleset =
        soloModesCoordinator.resolveQuickPlayRuleset(
            settings = settings,
            savedRulesets = _uiState.value.savedRulesets,
            installedLexicons = _uiState.value.installedLexicons,
            activeRuleset = _uiState.value.activeRuleset
        )

    // ---- Starting Local or P2P Match ----

    fun setQuickAiDifficulty(aiTier: Int) {
        val clamped = aiTier.coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)
        val nextQuick = _uiState.value.quickPlaySettings.copy(aiTier = clamped)
        updateQuickPlaySettings(nextQuick)
    }

    fun startCustomizedQuickPlay(clearSeries: Boolean = true) {
        val setup = soloModesCoordinator.buildCustomizedQuickPlay(
            settings = _uiState.value.quickPlaySettings,
            profile = _uiState.value.profile,
            savedRulesets = _uiState.value.savedRulesets,
            installedLexicons = _uiState.value.installedLexicons,
            activeRuleset = _uiState.value.activeRuleset,
            res = res()
        )
        _uiState.value = _uiState.value.copy(
            connectionMode = ConnectionMode.PASS_AND_PLAY,
            activeRuleset = setup.ruleset,
            lobbySeats = setup.seats,
            activeSeries = if (clearSeries) null else _uiState.value.activeSeries
        )
        // Passed on, so a mode still picked in the lobby (Item Mode, Shifty) can't replace what was chosen here.
        startLocalMatch(rulesetOverride = setup.ruleset.copy(shiftyIntervalTurns = 0))
    }

    fun startQuickMatchVsAi(aiTier: Int, clearSeries: Boolean = true) {
        val state = _uiState.value
        val quickSeats = soloModesCoordinator.buildQuickMatchVsAiSeats(
            aiTier = aiTier,
            aiStyle = state.quickPlaySettings.aiStyle,
            profile = state.profile,
            res = res()
        )
        // AI Ladder & Best-of-3 Series always run on an isolated Standard 15x15 ruleset (language/lexicon only)
        val ladderRuleset = buildIsolatedStandardRuleset(state)
        _uiState.value = state.copy(
            connectionMode = ConnectionMode.PASS_AND_PLAY,
            lobbySeats = quickSeats,
            activeSeries = if (clearSeries) null else state.activeSeries
        )
        startLocalMatch(rulesetOverride = ladderRuleset)
    }

    fun startBestOf3Series(aiTier: Int) {
        val clamped = aiTier.coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)
        val label = AppLocalization.computerSeatName(res(), clamped)
        _uiState.value = _uiState.value.copy(
            activeSeries = BestOfSeriesState(opponentLabel = label, aiTier = clamped, targetWins = 2)
        )
        startQuickMatchVsAi(clamped, clearSeries = false)
        _uiState.value = _uiState.value.let { state ->
            state.copy(activeSeries = state.activeSeries?.copy(currentMatchId = state.activeMatch?.matchId))
        }
    }

    /**
     * Launches a balanced **Shifty Mode** match directly with the chosen shift interval, board size,
     * and opponent mode (`0` = vs Computer, `1` = Pass & Play 2P, `2` = Solo), without overwriting
     * the user's Standard `activeRuleset`.
     */
    fun startShiftyMatch(
        intervalTurns: Int = com.competitivewords.core.engine.ShiftyBoardEngine.DEFAULT_INTERVAL_TURNS,
        boardSize: Int = 11,
        mode: Int = 0,
        aiTier: Int = _uiState.value.quickPlaySettings.aiTier,
        lineShiftsEnabled: Boolean = true,
        ringRotationEnabled: Boolean = false,
        ringCenterOnly: Boolean = false
    ) {
        val state = _uiState.value
        recordAchievementProgress { it.copy(shiftyMatchesPlayed = it.shiftyMatchesPlayed + 1) }
        val shiftyRuleset = buildIsolatedShiftyRuleset(
            state = state,
            boardSize = boardSize,
            intervalTurns = intervalTurns,
            lineShiftsEnabled = lineShiftsEnabled,
            ringRotationEnabled = ringRotationEnabled,
            ringCenterOnly = ringCenterOnly
        )
        val profile = state.profile
        when (mode) {
            2 -> {
                // Solo Shifty Mode
                _uiState.value = state.copy(
                    activeSeries = null
                )
                startSolitaireMatch(rulesetOverride = shiftyRuleset)
            }
            1 -> {
                // 2P Pass & Play Shifty Mode
                val seats = listOf(
                    PlayerSeat(0, profile.publicKeyHex, profile.displayName, PlayerKind.HUMAN),
                    PlayerSeat(1, "local-p2", res().getString(R.string.label_player_number, 2), PlayerKind.HUMAN)
                )
                _uiState.value = state.copy(
                    connectionMode = ConnectionMode.PASS_AND_PLAY,
                    lobbySeats = seats,
                    activeSeries = null
                )
                startLocalMatch(rulesetOverride = shiftyRuleset)
            }
            else -> {
                // vs Computer Shifty Mode
                val seats = soloModesCoordinator.buildQuickMatchVsAiSeats(
                    aiTier = aiTier,
                    aiStyle = state.quickPlaySettings.aiStyle,
                    profile = profile,
                    res = res()
                )
                _uiState.value = state.copy(
                    connectionMode = ConnectionMode.PASS_AND_PLAY,
                    lobbySeats = seats,
                    activeSeries = null
                )
                startLocalMatch(rulesetOverride = shiftyRuleset)
            }
        }
    }

    fun startDailyChallenge(isoDate: String = LocalDate.now().toString()) {
        synchronized(hostStateLock) {
            val built = soloModesCoordinator.buildDailyChallengeMatch(
                isoDate = isoDate,
                profile = _uiState.value.profile,
                installedLexicons = _uiState.value.installedLexicons,
                activeRuleset = _uiState.value.activeRuleset,
                dailyProgress = _uiState.value.dailyProgress,
                res = res()
            )
            applyBuiltSoloBundle(
                bundle = built,
                statusMsg = res().getString(R.string.status_daily_started, built.dailyIsoDate.orEmpty())
            )
        }
        ensureClockTickerRunning()
        val lexToWarm = activeLexicon
        if (lexToWarm != null) {
            viewModelScope.launch(Dispatchers.Default) { lexToWarm.root }
        }
    }

    fun startSolitaireMatch(rulesetOverride: Ruleset? = null) {
        synchronized(hostStateLock) {
            val built = soloModesCoordinator.buildSolitaireMatch(
                profile = _uiState.value.profile,
                ruleset = rulesetOverride ?: _uiState.value.activeRuleset,
                installedLexicons = _uiState.value.installedLexicons
            )
            applyBuiltSoloBundle(
                bundle = built,
                statusMsg = res().getString(R.string.status_solitaire_started)
            )
        }
        ensureClockTickerRunning()
    }

    private fun applyBuiltSoloBundle(
        bundle: SoloModesCoordinator.BuiltMatchBundle,
        statusMsg: String
    ) {
        leaveLiveLobbyForOwnGame()
        activeLexicon = bundle.lexicon
        activeDailyIsoDate = bundle.dailyIsoDate
        recentCommentaryIds.clear()
        soloHumanTurnSnapshots.clear()
        latestWebCommentary = null
        localBagTiles = bundle.remainingBagTiles
        currentMatchInitialBag = bundle.initialBagTiles
        val sortedState = applyActiveRackSortIfNeeded(bundle.state)
        _uiState.value = _uiState.value.copy(
            connectionMode = ConnectionMode.PASS_AND_PLAY,
            activeMatch = sortedState,
            draftPlacements = emptyList(),
            draftBlankExchanges = emptyList(),
            livePreview = null,
            selectedCursor = sortedState.board.startZone.squares().first(),
            inspectedTile = null,
            aiCommentary = null,
            hintLoading = false,
            activeHint = null,
            coachingLoading = false,
            missedPlayCoaching = null,
            coachingEvaluatedMatchId = null,
            newlyUnlockedBadges = emptyList(),
            newlyUnlockedMatchId = null,
            isReplayingSameTiles = bundle.isReplay,
            usedHintsInActiveMatch = false,
            statusMessage = statusMsg
        )
        persistCurrentMatch(sortedState)
        bumpWebStateVersion()
    }

    fun challengeLastPlay() {
        synchronized(hostStateLock) {
            val match = _uiState.value.activeMatch ?: return
            if (!isLocalHumansTurn(match)) return
            val liveSession = liveSessionFor(match)
            if (liveSession != null) {
                liveSession.submitLocalChallenge(match.activeSeatIndex)
                return
            }
            val (_, msg) = resolveChallengeInternal(match.activeSeatIndex)
            postStatus(msg)
        }
    }

    private fun resolveChallengeInternal(challengerSeat: Int): Pair<Boolean, String> {
        val match = _uiState.value.activeMatch ?: return false to "No active match"
        val lex = activeLexicon ?: return false to "Dictionary not loaded"
        val pending = match.pendingChallenge ?: return false to "No play to challenge"
        if (challengerSeat != match.activeSeatIndex || challengerSeat == pending.moverSeatIndex) {
            return false to "Cannot challenge right now"
        }
        val moverName = match.seats.getOrNull(pending.moverSeatIndex)?.displayName ?: "Player"
        val outcome = MatchEngine.applyChallenge(match, challengerSeat, lex)
        if (outcome.returnedDrawnTilesToBag.isNotEmpty()) {
            val pool = (localBagTiles.toList() + outcome.returnedDrawnTilesToBag).shuffled(Random.Default)
            localBagTiles = ArrayDeque(pool)
        }
        // A voided play isn't a turn to coach.
        if (outcome.upheld) soloHumanTurnSnapshots.removeAll { it.turnNumber == pending.turnNumber }
        val msg = when {
            outcome.upheld -> {
                if (sfxEnabled()) GameSoundEffects.playWordScored(false)
                res().getString(R.string.status_challenge_upheld, outcome.invalidWords.joinToString(", "))
            }
            match.ruleset.challengePolicy == ChallengePolicy.FIVE_POINT_PENALTY -> {
                if (sfxEnabled()) GameSoundEffects.playInvalidMove()
                res().getString(R.string.status_challenge_failed_pts, moverName)
            }
            else -> {
                if (sfxEnabled()) GameSoundEffects.playInvalidMove()
                res().getString(R.string.status_challenge_failed_turn)
            }
        }
        onLocalMatchUpdated(outcome.newState)
        postStatus(msg)
        return true to msg
    }

    fun startLocalMatch(rulesetOverride: Ruleset? = null) {
        if (rulesetOverride == null && _uiState.value.lobbyItemModeEnabled) {
            startLobbyItemModeMatch()
            return
        }
        leaveLiveLobbyForOwnGame()
        synchronized(hostStateLock) {
            val curState = _uiState.value
            val baseRuleset = rulesetOverride ?: when (curState.lobbyGameVariant) {
                LobbyGameVariant.SHIFTY -> buildIsolatedShiftyRuleset(curState)
                else -> curState.activeRuleset.copy(shiftyIntervalTurns = 0)
            }
            val mode = _uiState.value.connectionMode
            val seats = _uiState.value.lobbySeats.takeIf { it.size in 2..4 } ?: defaultLobbySeats(_uiState.value.profile)
            val isSoloLocalMatch = mode == ConnectionMode.PASS_AND_PLAY &&
                seats.count { it.kind == PlayerKind.HUMAN } <= 1
            val timedRuleset = if (isSoloLocalMatch) {
                baseRuleset.copy(
                    matchClock = applySoloTimerMultiplier(
                        clock = baseRuleset.matchClock,
                        multiplier = curState.accessibilitySettings.soloTimerMultiplier
                    )
                )
            } else {
                baseRuleset
            }
            val ruleset = Ruleset.withBagForSeats(timedRuleset, seats.size)
            if (mode != ConnectionMode.PASS_AND_PLAY && seats.count { it.kind == PlayerKind.HUMAN } < 2) {
                val isSameRoom = mode == ConnectionMode.LAN_WIFI ||
                    mode == ConnectionMode.LOCAL_WEB_HOST ||
                    mode == ConnectionMode.NEARBY_OFFLINE ||
                    mode == ConnectionMode.USB_DIRECT ||
                    mode == ConnectionMode.UHF_RADIO
                postStatus(
                    res().getString(
                        if (isSameRoom) R.string.lobby_same_room_min_humans_warning
                        else R.string.lobby_remote_min_humans_warning
                    )
                )
                return
            }
            val lex = lexiconRepo.buildCompositeLexicon(
                lexiconIds = ruleset.lexiconRefs.map { it.id },
                splitDigraphs = ruleset.splitDigraphsInMixedLanguage && ruleset.languageCodes.size > 1,
                overrides = ruleset.wordOverrides
            )
            activeLexicon = lex
            activeDailyIsoDate = null
            recentCommentaryIds.clear()
            soloHumanTurnSnapshots.clear()
            latestWebCommentary = null

            val bagSeed = com.competitivewords.core.util.DeterministicTileBag.generateSeed()
            val shuffledTiles = com.competitivewords.core.util.DeterministicTileBag.initialBag(ruleset, bagSeed)
            localBagTiles = ArrayDeque(shuffledTiles)
            currentMatchInitialBag = shuffledTiles

            val racks = mutableMapOf<Int, List<Tile>>()
            val counts = mutableMapOf<Int, Int>()
            for (seat in seats) {
                val drawn = drawFromLocalBag(ruleset.rackSize)
                racks[seat.seatIndex] = drawn
                counts[seat.seatIndex] = drawn.size
            }

            val state = MatchEngine.createInitialState(
                matchId = UUID.randomUUID().toString(),
                ruleset = ruleset,
                seats = seats,
                initialRacks = racks,
                initialRackCounts = counts,
                remainingBagCount = localBagTiles.size
            ).copy(bagSeed = bagSeed)
            if (isRemoteTurnExchangeMode(_uiState.value.connectionMode)) {
                val creatorSeat = seats.firstOrNull {
                    it.kind == PlayerKind.HUMAN && matchesLocalPlayerId(it.playerId, _uiState.value.profile.publicKeyHex)
                }?.seatIndex ?: seats.firstOrNull { it.kind == PlayerKind.HUMAN }?.seatIndex ?: 0
                localRemoteSeatByMatchId[state.matchId] = creatorSeat
            }
            val topo = AppLocalization.topologyLabel(res(), ruleset.topology)
            val sortedState = applyActiveRackSortIfNeeded(state)
            _uiState.value = _uiState.value.copy(
                activeMatch = sortedState,
                draftPlacements = emptyList(),
                draftBlankExchanges = emptyList(),
                livePreview = null,
                selectedCursor = sortedState.board.startZone.squares().first(),
                inspectedTile = null,
                aiCommentary = null,
                hintLoading = false,
                activeHint = null,
                coachingLoading = false,
                missedPlayCoaching = null,
                coachingEvaluatedMatchId = null,
                newlyUnlockedBadges = emptyList(),
                newlyUnlockedMatchId = null,
                isReplayingSameTiles = false,
                usedHintsInActiveMatch = false,
                statusMessage = res().getString(R.string.status_match_started, ruleset.boardWidth, ruleset.boardHeight, topo)
            )
            persistCurrentMatch(sortedState)
            bumpWebStateVersion()
        }
        ensureClockTickerRunning()
        val lexToWarm = activeLexicon
        val hasAiSeat = _uiState.value.activeMatch?.seats?.any { it.kind == PlayerKind.AI } == true
        if (lexToWarm != null && hasAiSeat) {
            viewModelScope.launch(Dispatchers.Default) { lexToWarm.root }
        }
        maybeTriggerAiTurn()
    }

    fun canRematch(match: MatchState): Boolean {
        val fbRoom = _uiState.value.activeFirebaseRoom
        if (fbRoom != null && fbRoom.members.size in 2..4 && firebaseCoordinator.isEnabled) {
            return match.status == MatchStatus.FINISHED
        }
        // Between phones, the same group has to be here still, and not already setting up its next match.
        if (match.matchId == _uiState.value.liveP2pMatchId) {
            return match.status == MatchStatus.FINISHED && liveSessionFor(match) != null &&
                _uiState.value.liveLobbyPeers.isNotEmpty()
        }
        return liveSessionFor(match) == null && match.seats.size in 2..4
    }

    fun canReplayCurrentMatchWithSameTiles(): Boolean =
        liveSessionFor(_uiState.value.activeMatch) == null &&
            _uiState.value.activeFirebaseRoom == null &&
            currentMatchInitialBag.isNotEmpty() &&
            _uiState.value.activeMatch != null

    /**
     * Immediately starts a fresh match with the exact same ruleset and seats — supporting both
     * local/browser games AND one-tap Firebase Cloud rematches inside the same room!
     */
    fun rematchCurrentMatch() {
        val finished = _uiState.value.activeMatch ?: return
        if (!canRematch(finished)) return

        val fbRoom = _uiState.value.activeFirebaseRoom
        if (fbRoom != null && firebaseCoordinator.isEnabled) {
            _uiState.value = _uiState.value.copy(firebaseBusy = true, firebaseError = null)
            viewModelScope.launch {
                val resRematch = firebaseCoordinator.startOneTapCloudRematch(fbRoom, finished.ruleset)
                resRematch.onSuccess { (newState, remainingBag, initialBag) ->
                    val refreshedRoom = fbRoom.copy(
                        status = RoomStatus.IN_PROGRESS,
                        matchId = newState.matchId,
                        turnNumber = 0,
                        rematchCount = fbRoom.rematchCount + 1
                    )
                    applyAsyncCloudRoomAndSnapshot(
                        room = refreshedRoom,
                        snapshot = ActiveMatchSnapshot(
                            state = newState,
                            remainingBagTiles = remainingBag,
                            savedEpochMs = System.currentTimeMillis(),
                            initialBagTiles = initialBag,
                            isReplay = false,
                            connectionModeName = ConnectionMode.FIREBASE_CLOUD.name
                        )
                    )
                    attachAsyncCloudObservers(refreshedRoom.id)
                    _uiState.value = _uiState.value.copy(
                        firebaseBusy = false,
                        statusMessage = res().getString(R.string.status_rematch_started)
                    )
                }.onFailure { err ->
                    _uiState.value = _uiState.value.copy(
                        firebaseBusy = false,
                        firebaseError = err.localizedMessage ?: "Could not start cloud rematch."
                    )
                }
            }
            return
        }

        val liveSession = liveSessionFor(finished)
        if (liveSession != null) {
            if (!liveSession.isMatchOver) return
            val profile = _uiState.value.profile
            val seats = seatsForNextLiveGame(
                finished.seats, profile.publicKeyHex, profile.displayName, liveSession.connectedPeers()
            )
            if (seats.size < 2) postStatus(res().getString(R.string.lobby_live_connect_everyone))
            else startLiveMatch(liveSession, seats, finished.ruleset)
            return
        }

        val ruleset = Ruleset.withBagForSeats(finished.ruleset, finished.seats.size)
        val bagSeed = com.competitivewords.core.util.DeterministicTileBag.generateSeed()
        startMatchFromOrderedBag(
            ruleset = ruleset,
            seats = finished.seats,
            orderedBag = com.competitivewords.core.util.DeterministicTileBag.initialBag(ruleset, bagSeed),
            isSameTilesReplay = false,
            statusMsg = res().getString(R.string.status_rematch_started),
            bagSeed = bagSeed,
            follows = finished
        )
    }

    fun rematchCloudRoomFromHistory(
        roomId: String,
        ruleset: Ruleset,
        onMatchReady: () -> Unit
    ) {
        if (!firebaseCoordinator.isEnabled || roomId.isBlank()) return
        val existingRoom = _uiState.value.myFirebaseRooms.firstOrNull { it.id == roomId }
        _uiState.value = _uiState.value.copy(firebaseBusy = true, firebaseError = null)
        viewModelScope.launch {
            val targetRoom = existingRoom ?: firebaseCoordinator.loadRoomAndSnapshot(roomId).getOrNull()?.first
            if (targetRoom == null) {
                _uiState.value = _uiState.value.copy(
                    firebaseBusy = false,
                    statusMessage = res().getString(R.string.fb_status_room_closed)
                )
                return@launch
            }
            val resRematch = firebaseCoordinator.startOneTapCloudRematch(targetRoom, ruleset)
            resRematch.onSuccess { (newState, remainingBag, initialBag) ->
                val refreshedRoom = targetRoom.copy(
                    status = RoomStatus.IN_PROGRESS,
                    matchId = newState.matchId,
                    turnNumber = 0,
                    rematchCount = targetRoom.rematchCount + 1
                )
                applyAsyncCloudRoomAndSnapshot(
                    room = refreshedRoom,
                    snapshot = ActiveMatchSnapshot(
                        state = newState,
                        remainingBagTiles = remainingBag,
                        savedEpochMs = System.currentTimeMillis(),
                        initialBagTiles = initialBag,
                        isReplay = false,
                        connectionModeName = ConnectionMode.FIREBASE_CLOUD.name
                    )
                )
                attachAsyncCloudObservers(refreshedRoom.id)
                _uiState.value = _uiState.value.copy(
                    firebaseBusy = false,
                    statusMessage = res().getString(R.string.status_rematch_started)
                )
                onMatchReady()
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    firebaseBusy = false,
                    firebaseError = err.localizedMessage ?: "Could not start cloud rematch."
                )
            }
        }
    }

    /**
     * Replays the currently finished match using the exact same initial shuffled tile draw order (Issue #43).
     */
    fun replayCurrentMatchWithSameTiles(): Boolean {
        val finished = _uiState.value.activeMatch ?: return false
        if (!canReplayCurrentMatchWithSameTiles()) return false
        return startMatchFromOrderedBag(
            ruleset = finished.ruleset,
            seats = finished.seats,
            orderedBag = currentMatchInitialBag,
            isSameTilesReplay = true,
            statusMsg = res().getString(R.string.replay_same_tiles_started),
            bagSeed = finished.bagSeed,
            follows = finished
        )
    }

    /**
     * Replays any previously completed match from Match History with the exact same tile draw order (Issue #43).
     */
    fun replayHistoryMatchWithSameTiles(entry: MatchHistoryEntry): Boolean {
        val ruleset = entry.rulesetSnapshot ?: return false
        val seats = entry.seatsSnapshot
        if (!entry.canReplaySameTiles) return false
        val installed = _uiState.value.installedLexicons
        val resolvedLexRefs = ruleset.lexiconRefs.ifEmpty {
            ruleset.languageCodes.mapNotNull { lang ->
                installed.firstOrNull { it.languageCode.equals(lang, ignoreCase = true) }
            }.ifEmpty { installed.take(1) }
        }
        return startMatchFromOrderedBag(
            ruleset = ruleset.copy(lexiconRefs = resolvedLexRefs),
            seats = seats,
            orderedBag = entry.initialBagTiles,
            isSameTilesReplay = true,
            statusMsg = res().getString(R.string.replay_same_tiles_started)
        )
    }

    private fun startMatchFromOrderedBag(
        ruleset: Ruleset,
        seats: List<PlayerSeat>,
        orderedBag: List<Tile>,
        isSameTilesReplay: Boolean,
        statusMsg: String,
        bagSeed: Long? = null,
        follows: MatchState? = null
    ): Boolean {
        if (!DeterministicBagReplay.canReplay(orderedBag, ruleset, seats.size)) return false
        leaveLiveLobbyForOwnGame()
        // A rematch of a game sent by text, QR or NFC is sent the same way, from the same seat.
        val remoteMode = _uiState.value.connectionMode.takeIf { follows != null && isRemoteTurnExchangeMode(it) }
        val remoteSeat = if (remoteMode != null && follows != null) {
            localRemoteSeatByMatchId[follows.matchId]
                ?: follows.seats.firstOrNull {
                    it.kind == PlayerKind.HUMAN && matchesLocalPlayerId(it.playerId, _uiState.value.profile.publicKeyHex)
                }?.seatIndex
                ?: resolveLocalRemoteSeatIndex(follows)
        } else null
        // Otherwise everyone plays on this phone, including anyone who had another device before.
        val matchSeats = if (remoteMode != null) seats else seats.map { seat ->
            if (seat.playerId.startsWith("nearby-human-") || seat.playerId.startsWith("remote-human-")) {
                seat.copy(playerId = "local-human-${seat.seatIndex}")
            } else seat
        }
        synchronized(hostStateLock) {
            val lex = lexiconRepo.buildCompositeLexicon(
                lexiconIds = ruleset.lexiconRefs.map { it.id },
                splitDigraphs = ruleset.splitDigraphsInMixedLanguage && ruleset.languageCodes.size > 1,
                overrides = ruleset.wordOverrides
            )
            activeLexicon = lex
            activeDailyIsoDate = null
            recentCommentaryIds.clear()
            soloHumanTurnSnapshots.clear()
            latestWebCommentary = null

            val deal = DeterministicBagReplay.createMatchFromOrderedBag(
                matchId = UUID.randomUUID().toString(),
                ruleset = ruleset,
                seats = matchSeats,
                orderedBag = orderedBag
            )
            localBagTiles = ArrayDeque(deal.remainingBag)
            currentMatchInitialBag = orderedBag.toList()
            val state = applyActiveRackSortIfNeeded(deal.state.copy(bagSeed = bagSeed))
            if (remoteSeat != null) localRemoteSeatByMatchId[state.matchId] = remoteSeat

            _uiState.value = _uiState.value.copy(
                connectionMode = remoteMode ?: ConnectionMode.PASS_AND_PLAY,
                activeRuleset = ruleset,
                lobbySeats = matchSeats,
                activeSeries = _uiState.value.activeSeries?.let { series ->
                    if (follows != null && series.includes(follows.matchId)) series.copy(currentMatchId = state.matchId) else series
                },
                activeMatch = state,
                draftPlacements = emptyList(),
                draftBlankExchanges = emptyList(),
                livePreview = null,
                selectedCursor = state.board.startZone.squares().first(),
                pendingBlankCoord = null,
                pendingAmbiguousLoop = null,
                handoffSeatName = null,
                inspectedTile = null,
                aiCommentary = null,
                hintLoading = false,
                activeHint = null,
                coachingLoading = false,
                missedPlayCoaching = null,
                coachingEvaluatedMatchId = null,
                newlyUnlockedBadges = emptyList(),
                newlyUnlockedMatchId = null,
                isReplayingSameTiles = isSameTilesReplay,
                usedHintsInActiveMatch = false,
                statusMessage = statusMsg
            )
            persistCurrentMatch(state)
            bumpWebStateVersion()
        }
        ensureClockTickerRunning()
        val lexToWarm = activeLexicon
        if (lexToWarm != null && seats.any { it.kind == PlayerKind.AI }) {
            viewModelScope.launch(Dispatchers.Default) { lexToWarm.root }
        }
        maybeTriggerAiTurn()
        return true
    }

    // ---- Progressive Hint Coach (offline solo vs AI, Solitaire, & casual local play; disabled in online/tournament) ----

    fun isSoloVsAiMatch(match: MatchState): Boolean =
        liveSessionFor(match) == null &&
            !isActiveFirebaseCloudMatch() &&
            match.seats.count { it.kind == PlayerKind.HUMAN } == 1 &&
            !match.seats.any { it.playerId.startsWith("web-") }

    fun canUseSoloHint(match: MatchState): Boolean =
        match.status == MatchStatus.IN_PROGRESS &&
            liveSessionFor(match) == null &&
            !isActiveFirebaseCloudMatch() &&
            !match.seats.any { it.playerId.startsWith("web-") } &&
            !match.ruleset.overrideLock &&
            isLocalHumansTurn(match)

    fun setCoachMode(mode: RackLeaveEvaluator.CoachMode) {
        if (_uiState.value.coachMode == mode) return
        _uiState.value = _uiState.value.copy(coachMode = mode)
        if (_uiState.value.activeHint != null && !_uiState.value.hintLoading) {
            requestSoloHint(forceRefresh = true)
        }
        val activeMatch = _uiState.value.activeMatch
        if (activeMatch != null && activeMatch.status == MatchStatus.FINISHED && soloHumanTurnSnapshots.isNotEmpty()) {
            launchPostGameCoaching(activeMatch)
        }
    }

    /** Keeps [matchId] from counting toward this player's achievements, now and after the game is reopened. */
    private fun noteOwnHint(matchId: String) {
        if (matchId in _uiState.value.hintedMatchIds) return
        val hinted = storage.markHintTaken(_uiState.value.profile.publicKeyHex, matchId)
        _uiState.value = _uiState.value.copy(hintedMatchIds = hinted)
    }

    fun requestSoloHint(forceRefresh: Boolean = false) {
        val match = _uiState.value.activeMatch ?: return
        val lex = activeLexicon ?: return
        if (!canUseSoloHint(match) || _uiState.value.hintLoading) return

        // Progressive Stage 1 -> Stage 2 reveal if an anchor hint is already active
        val existing = _uiState.value.activeHint
        if (!forceRefresh && existing != null && existing.stage == 1 && !existing.isSwapOrPass) {
            revealSoloHintMove()
            return
        }

        val targetMatchId = match.matchId
        val targetTurn = match.turnNumber
        val targetSeat = match.activeSeatIndex
        val requestedCoachMode = _uiState.value.coachMode
        val preserveStage = if (forceRefresh && existing != null) existing.stage else 1
        val alreadyFlagged = _uiState.value.usedHintsInActiveMatch
        _uiState.value = _uiState.value.copy(
            hintLoading = true,
            activeHint = null,
            usedHintsInActiveMatch = true
        )
        // On a shared phone, another player's hint leaves this player's achievements alone.
        if (match.activePlayerSeat.playerId == _uiState.value.profile.publicKeyHex) noteOwnHint(match.matchId)
        if (!alreadyFlagged) {
            persistCurrentMatch(match)
        }
        viewModelScope.launch {
            val activeSymbols = LanguageRegistry.resolveTileDistribution(match.ruleset).nonBlankSymbols
            val decision = withContext(Dispatchers.Default) {
                AiPlayerEngine.decide(
                    state = match,
                    seatIndex = targetSeat,
                    lexicon = lex,
                    tier = 10,
                    activeSymbols = activeSymbols,
                    budgetMs = 1_400L,
                    coachMode = requestedCoachMode
                )
            }
            val current = _uiState.value.activeMatch
            if (current == null || current.matchId != targetMatchId || current.turnNumber != targetTurn) {
                _uiState.value = _uiState.value.copy(hintLoading = false)
                return@launch
            }
            val suggestion = if (decision.action is TurnAction.PlayWords && decision.chosen != null) {
                val chosen = decision.chosen!!
                val play = decision.action as TurnAction.PlayWords
                val playPlacements = play.placements
                val primaryWord = chosen.primaryFormedWord
                val axis = primaryWord?.axis ?: if (playPlacements.size >= 2 && playPlacements.all { it.coord.x == playPlacements.first().coord.x }) {
                    Axis.VERTICAL
                } else {
                    Axis.HORIZONTAL
                }
                val isReversed = primaryWord?.isReversed == true
                val anchorCoord = primaryWord?.coords?.firstOrNull() ?: playPlacements.firstOrNull()?.coord
                val rack = match.racks[targetSeat].orEmpty()
                val rackBefore = MatchEngine.applyBlankExchanges(match.board, rack, play.blankExchanges)?.second ?: rack
                val usedIds = playPlacements.map { it.tileId }.toSet()
                val remainingLeave = rackBefore.filterNot { it.id in usedIds }
                val leaveAnalysis = RackLeaveEvaluator.analyzeLeave(
                    rackBefore = rackBefore,
                    leave = remainingLeave,
                    englishValues = match.ruleset.languageCodes.firstOrNull().equals("en", ignoreCase = true)
                )
                SoloHintSuggestion(
                    words = chosen.displayWords,
                    score = chosen.rawScore,
                    placements = playPlacements,
                    blankExchanges = play.blankExchanges,
                    isSwapOrPass = false,
                    stage = preserveStage,
                    anchorCoord = anchorCoord,
                    axis = axis,
                    isReversed = isReversed,
                    hasHouseRuleBonus = chosen.hasHouseRuleBonus,
                    leaveEquity = leaveAnalysis.leaveEquity,
                    leaveReasonCode = leaveAnalysis.reasonCode,
                    keptLeaveSymbols = leaveAnalysis.keptSymbols,
                    coachMode = requestedCoachMode
                )
            } else {
                SoloHintSuggestion(
                    words = emptyList(),
                    score = 0,
                    placements = emptyList(),
                    isSwapOrPass = true,
                    stage = 2,
                    coachMode = requestedCoachMode
                )
            }
            _uiState.value = _uiState.value.copy(
                hintLoading = false,
                activeHint = suggestion,
                selectedCursor = suggestion.anchorCoord ?: _uiState.value.selectedCursor,
                cursorAxis = suggestion.axis,
                cursorStepDir = if (suggestion.isReversed) -1 else 1
            )
        }
    }

    fun revealSoloHintMove() {
        val hint = _uiState.value.activeHint ?: return
        if (hint.stage >= 2) return
        _uiState.value = _uiState.value.copy(activeHint = hint.copy(stage = 2))
    }

    fun applySoloHintToDraft() {
        val match = _uiState.value.activeMatch ?: return
        val hint = _uiState.value.activeHint ?: return
        if (!canUseSoloHint(match) || hint.isSwapOrPass || hint.placements.isEmpty()) return
        // A blank the play takes off the board is on the rack only once it has been exchanged.
        val rackById = MatchEngine.applyBlankExchanges(
            match.board, match.racks[match.activeSeatIndex].orEmpty(), hint.blankExchanges
        )?.second.orEmpty().associateBy { it.id }
        val drafts = hint.placements.mapNotNull { p ->
            val tile = rackById[p.tileId] ?: return@mapNotNull null
            DraftPlacement(coord = p.coord, tile = tile, assignedBlankSymbol = p.assignedBlankSymbol)
        }
        // Part of a play is not the play that was suggested.
        if (drafts.size != hint.placements.size) return
        val preview = computePreview(match, drafts, blankExchanges = hint.blankExchanges)
        _uiState.value = _uiState.value.copy(
            draftPlacements = drafts,
            draftBlankExchanges = hint.blankExchanges,
            livePreview = preview,
            activeHint = null,
            selectedCursor = drafts.first().coord,
            statusMessage = null
        )
        if (_uiState.value.accessibilitySettings.enableSoundEffects) {
            GameSoundEffects.playTileTap()
        }
    }

    fun dismissSoloHint() {
        _uiState.value = _uiState.value.copy(activeHint = null)
    }

    // ---- Interactive Board Placement ----

    fun tapBoardSquare(coord: Coord) {
        // Item #11: tapping a square that holds a draft letter recalls that single letter back to the Rack
        if (_uiState.value.draftPlacements.any { it.coord == coord }) {
            recallSingleDraftTile(coord)
            return
        }

        // Tapping a committed (played) tile shows who played words with that letter & how each word scored
        val match = _uiState.value.activeMatch
        if (match != null && match.board.tileAt(coord) != null) {
            val inspection = TileInspector.inspectPlayedTile(match, coord)
            if (inspection != null) {
                _uiState.value = _uiState.value.copy(inspectedTile = inspection, statusMessage = null)
            }
            return
        }
        if (match != null && match.board.isBlocked(coord)) {
            postStatus(res().getString(R.string.err_move_square_blocked))
            return
        }

        // Tap-Tile-First accessibility mode: if a rack tile is selected, tapping any open square places it directly
        val selectedTileId = _uiState.value.selectedRackTileId
        if (_uiState.value.accessibilitySettings.tapTileFirstMode &&
            selectedTileId != null &&
            match != null &&
            isLocalHumansTurn(match)
        ) {
            val seat = visibleLocalSeatIndex(match)
            val draftIds = _uiState.value.draftPlacements.map { it.tile.id }.toSet()
            val selectedTile = match.racks[seat].orEmpty().firstOrNull { it.id == selectedTileId && it.id !in draftIds }
            if (selectedTile != null) {
                _uiState.value = _uiState.value.copy(selectedRackTileId = null, selectedCursor = coord)
                placeRackTileAtCoord(selectedTile, coord, advanceCursor = false)
                return
            } else {
                _uiState.value = _uiState.value.copy(selectedRackTileId = null)
            }
        }

        val drafts = _uiState.value.draftPlacements
        val lockedAxis = lockedDraftAxis(drafts)
        val prev = _uiState.value.selectedCursor
        val ruleset = match?.ruleset ?: _uiState.value.activeRuleset
        val curAxis = _uiState.value.cursorAxis
        val curDir = sanitizeStepDir(ruleset, curAxis, _uiState.value.cursorStepDir)
        val (nextAxis, nextDir) = when {
            lockedAxis != null -> {
                val lockedDir = sanitizeStepDir(ruleset, lockedAxis, curDir)
                val allowRev = if (lockedAxis == Axis.HORIZONTAL) ruleset.allowReverseHorizontal else ruleset.allowReverseVertical
                if (prev == coord && allowRev) lockedAxis to -lockedDir else lockedAxis to lockedDir
            }
            drafts.size == 1 && coord.y == drafts.first().coord.y && coord.x != drafts.first().coord.x -> {
                val dir = if (coord.x < drafts.first().coord.x && ruleset.allowReverseHorizontal) -1 else 1
                Axis.HORIZONTAL to dir
            }
            drafts.size == 1 && coord.x == drafts.first().coord.x && coord.y != drafts.first().coord.y -> {
                val dir = if (coord.y < drafts.first().coord.y && ruleset.allowReverseVertical) -1 else 1
                Axis.VERTICAL to dir
            }
            prev == coord -> nextCursorDirection(ruleset, curAxis, curDir)
            else -> curAxis to curDir
        }
        _uiState.value = _uiState.value.copy(
            selectedCursor = coord,
            cursorAxis = nextAxis,
            cursorStepDir = nextDir,
            statusMessage = null
        )
    }

    fun dismissTileInspection() {
        _uiState.value = _uiState.value.copy(inspectedTile = null)
    }

    fun dismissAiCommentary() {
        _uiState.value = _uiState.value.copy(aiCommentary = null)
    }

    fun toggleCursorDirection() {
        val match = _uiState.value.activeMatch
        val ruleset = match?.ruleset ?: _uiState.value.activeRuleset
        val drafts = _uiState.value.draftPlacements
        val locked = lockedDraftAxis(drafts)
        val curAxis = _uiState.value.cursorAxis
        val curDir = sanitizeStepDir(ruleset, curAxis, _uiState.value.cursorStepDir)
        if (locked != null) {
            val allowRev = if (locked == Axis.HORIZONTAL) ruleset.allowReverseHorizontal else ruleset.allowReverseVertical
            if (allowRev) {
                val flipped = -sanitizeStepDir(ruleset, locked, curDir)
                _uiState.value = _uiState.value.copy(cursorAxis = locked, cursorStepDir = flipped, statusMessage = null)
            } else {
                postStatus(res().getString(R.string.status_undo_before_direction))
            }
            return
        }
        val (nextAxis, nextDir) = nextCursorDirection(ruleset, curAxis, curDir)
        _uiState.value = _uiState.value.copy(cursorAxis = nextAxis, cursorStepDir = nextDir, statusMessage = null)
    }

    private fun sanitizeStepDir(ruleset: Ruleset, axis: Axis, stepDir: Int): Int {
        val allowRev = if (axis == Axis.HORIZONTAL) ruleset.allowReverseHorizontal else ruleset.allowReverseVertical
        return if (stepDir < 0 && allowRev) -1 else 1
    }

    private fun nextCursorDirection(ruleset: Ruleset, currentAxis: Axis, currentDir: Int): Pair<Axis, Int> {
        val options = buildList {
            add(Axis.HORIZONTAL to 1)
            add(Axis.VERTICAL to 1)
            if (ruleset.allowReverseHorizontal) add(Axis.HORIZONTAL to -1)
            if (ruleset.allowReverseVertical) add(Axis.VERTICAL to -1)
        }
        val idx = options.indexOfFirst { it.first == currentAxis && it.second == currentDir }
        return options[(idx + 1) % options.size]
    }

    fun recallSingleDraftTile(coord: Coord) {
        val match = _uiState.value.activeMatch ?: return
        val remaining = _uiState.value.draftPlacements.filterNot { it.coord == coord }
        val sortedMatch = applyActiveRackSortIfNeeded(match)
        val preview = computePreview(sortedMatch, remaining)
        _uiState.value = _uiState.value.copy(
            activeMatch = sortedMatch,
            draftPlacements = remaining,
            selectedCursor = coord,
            livePreview = preview,
            pendingAmbiguousLoop = null,
            statusMessage = null
        )
    }

    /** Hardware keyboard support (Issue #15): recalls the most recently placed draft tile. */
    fun recallLastDraftTile(): Boolean {
        val last = _uiState.value.draftPlacements.lastOrNull() ?: return false
        recallSingleDraftTile(last.coord)
        return true
    }

    /** Hardware keyboard support (Issue #15): moves the board cursor by (dx, dy), respecting board wrapping. */
    fun moveCursorBy(dx: Int, dy: Int) {
        val match = _uiState.value.activeMatch ?: return
        val board = match.board
        val cur = _uiState.value.selectedCursor ?: board.startZone.squares().firstOrNull() ?: Coord(0, 0)
        val nx = if (board.topology.wrapHorizontal) {
            Math.floorMod(cur.x + dx, board.width)
        } else {
            (cur.x + dx).coerceIn(0, board.width - 1)
        }
        val ny = if (board.topology.wrapVertical) {
            Math.floorMod(cur.y + dy, board.height)
        } else {
            (cur.y + dy).coerceIn(0, board.height - 1)
        }
        var nextCoord = Coord(nx, ny)
        if (board.isBlocked(nextCoord) && (dx != 0 || dy != 0)) {
            var probe = nextCoord
            val maxSteps = maxOf(board.width, board.height)
            var found: Coord? = null
            repeat(maxSteps) {
                val px = if (board.topology.wrapHorizontal) Math.floorMod(probe.x + dx, board.width) else probe.x + dx
                val py = if (board.topology.wrapVertical) Math.floorMod(probe.y + dy, board.height) else probe.y + dy
                if (px !in 0 until board.width || py !in 0 until board.height) return@repeat
                probe = Coord(px, py)
                if (!board.isBlocked(probe)) {
                    found = probe
                    return@repeat
                }
            }
            nextCoord = found ?: cur
        }
        val drafts = _uiState.value.draftPlacements
        val locked = lockedDraftAxis(drafts)
        val ruleset = match.ruleset
        val (nextAxis, nextDir) = when {
            locked != null -> locked to sanitizeStepDir(ruleset, locked, _uiState.value.cursorStepDir)
            dx != 0 && drafts.isEmpty() -> Axis.HORIZONTAL to (if (dx < 0 && ruleset.allowReverseHorizontal) -1 else 1)
            dy != 0 && drafts.isEmpty() -> Axis.VERTICAL to (if (dy < 0 && ruleset.allowReverseVertical) -1 else 1)
            else -> _uiState.value.cursorAxis to sanitizeStepDir(ruleset, _uiState.value.cursorAxis, _uiState.value.cursorStepDir)
        }
        _uiState.value = _uiState.value.copy(
            selectedCursor = nextCoord,
            cursorAxis = nextAxis,
            cursorStepDir = nextDir,
            statusMessage = null
        )
    }

    /**
     * Hardware keyboard support (Issue #15): types a symbol from the local player's rack onto the cursor square.
     * Matches an unused regular tile first; falls back to an unused Blank tile if [rawSymbol] is valid in the language.
     */
    fun typeSymbolFromKeyboard(rawSymbol: String): Boolean {
        val match = _uiState.value.activeMatch ?: return false
        if (!isLocalHumansTurn(match)) return false
        val sym = rawSymbol.trim().uppercase()
        if (sym.isEmpty()) return false
        val seat = visibleLocalSeatIndex(match)
        val draftIds = _uiState.value.draftPlacements.map { it.tile.id }.toSet()
        val available = match.racks[seat].orEmpty().filterNot { it.id in draftIds }
        val cursor = _uiState.value.selectedCursor ?: match.board.startZone.squares().firstOrNull() ?: Coord(0, 0)
        if (!canDropTileAt(cursor)) {
            postStatus(res().getString(R.string.status_single_line_only))
            return true
        }
        val directTile = available.firstOrNull { !it.isBlank && it.symbol.equals(sym, ignoreCase = true) }
        if (directTile != null) {
            addDraftPlacement(DraftPlacement(cursor, directTile), advanceCursor = true)
            return true
        }
        val blankTile = available.firstOrNull { it.isBlank }
        if (blankTile != null) {
            val validSymbols = LanguageRegistry.resolveTileDistribution(match.ruleset).nonBlankSymbols
            val matchedSymbol = validSymbols.firstOrNull { it.equals(sym, ignoreCase = true) }
            if (matchedSymbol != null) {
                addDraftPlacement(DraftPlacement(cursor, blankTile, assignedBlankSymbol = matchedSymbol), advanceCursor = true)
                return true
            }
        }
        return false
    }

    fun placeRackTileAtCursor(tile: Tile) {
        val match = _uiState.value.activeMatch ?: return
        val cursor = _uiState.value.selectedCursor ?: match.board.startZone.squares().first()
        placeRackTileAtCoord(tile, cursor, advanceCursor = true)
    }

    private fun isActiveFirebaseCloudMatch(): Boolean =
        _uiState.value.connectionMode == ConnectionMode.FIREBASE_CLOUD && _uiState.value.activeFirebaseRoom != null

    private fun isRemoteTurnExchangeMode(mode: ConnectionMode = _uiState.value.connectionMode): Boolean =
        mode == ConnectionMode.SMS_MMS_RCS || mode == ConnectionMode.UHF_RADIO

    private fun matchesLocalPlayerId(seatPlayerId: String, localPublicKey: String): Boolean {
        if (seatPlayerId.isBlank() || localPublicKey.isBlank()) return false
        if (seatPlayerId == localPublicKey) return true
        val shortKey = localPublicKey.take(16)
        return (seatPlayerId.length >= 12 && shortKey.startsWith(seatPlayerId)) ||
            seatPlayerId.startsWith(shortKey)
    }

    private fun isOtherDeviceHumanSeat(seat: PlayerSeat): Boolean {
        if (seat.kind != PlayerKind.HUMAN) return false
        return seat.playerId.startsWith("web-") ||
            seat.playerId.startsWith("nearby-human-") ||
            seat.playerId.startsWith("remote-human-")
    }

    /**
     * The seats played on this phone when two or more players of a multi-device match share it: the
     * lobby creator and the players added there as "on this phone". Empty in every other case.
     */
    fun seatsSharingThisPhone(seats: List<PlayerSeat>, state: AppUiState = _uiState.value): Set<Int> {
        val humans = seats.filter { it.kind == PlayerKind.HUMAN }
        val own = humans.filter { matchesLocalPlayerId(it.playerId, state.profile.publicKeyHex) }
        val sharing = humans.filter { it.playerId.startsWith("local-human-") }
        if (own.isEmpty() || sharing.isEmpty() || humans.none { isOtherDeviceHumanSeat(it) }) return emptySet()
        return (own + sharing).map { it.seatIndex }.toSet()
    }

    private fun resolveLocalRemoteSeatIndex(match: MatchState): Int {
        val humanSeats = match.seats.filter { it.kind == PlayerKind.HUMAN && !it.playerId.startsWith("web-") }
        if (humanSeats.size <= 1) {
            return humanSeats.firstOrNull()?.seatIndex ?: match.activeSeatIndex
        }
        val localKey = _uiState.value.profile.publicKeyHex
        val hasExplicitOtherDeviceSeat = humanSeats.any { isOtherDeviceHumanSeat(it) }
        val isHostDevice = humanSeats.any { matchesLocalPlayerId(it.playerId, localKey) }
        if (hasExplicitOtherDeviceSeat && isHostDevice) {
            val active = match.activePlayerSeat
            if (active.kind == PlayerKind.HUMAN &&
                (matchesLocalPlayerId(active.playerId, localKey) || active.playerId.startsWith("local-human-"))
            ) {
                return active.seatIndex
            }
        }
        localRemoteSeatByMatchId[match.matchId]?.let { savedSeat ->
            if (match.seats.any { it.seatIndex == savedSeat && it.kind == PlayerKind.HUMAN }) {
                return savedSeat
            }
        }
        humanSeats.firstOrNull { matchesLocalPlayerId(it.playerId, localKey) }?.let { matched ->
            localRemoteSeatByMatchId[match.matchId] = matched.seatIndex
            return matched.seatIndex
        }
        // Default to the first human seat (match creator) — never reveal a remote human opponent's rack.
        return humanSeats.first().seatIndex
    }

    private fun shuffleBagAfterSwap(match: MatchState, returned: List<Tile>): List<Tile> {
        val seed = match.bagSeed
        return if (seed != null) {
            com.competitivewords.core.util.DeterministicTileBag.shuffleAfterSwap(
                remainingBag = localBagTiles.toList(),
                returnedTiles = returned,
                bagSeed = seed,
                turnNumber = match.turnNumber
            )
        } else {
            (localBagTiles.toList() + returned).shuffled(Random.Default)
        }
    }

    /** Whether [match] can't change the Elo rating: against other people, only live cheat-proof matches do. */
    fun isUnratedMatch(match: MatchState): Boolean =
        match.eloFrozen || (match.seats.count { it.kind == PlayerKind.HUMAN } > 1 && liveSessionFor(match) == null)

    fun visibleLocalSeatIndex(match: MatchState): Int {
        if (liveSessionFor(match) != null || isActiveFirebaseCloudMatch()) {
            FirebaseSessionCoordinator.resolveLocalSeatIndex(
                room = _uiState.value.activeFirebaseRoom,
                match = match,
                localUid = authenticatedUid,
                localPeerId = _uiState.value.profile.publicKeyHex
            )?.let { return it }
        }
        if (isRemoteTurnExchangeMode()) {
            return resolveLocalRemoteSeatIndex(match)
        }
        val active = match.activePlayerSeat
        if (active.kind == PlayerKind.HUMAN && !isOtherDeviceHumanSeat(active)) {
            return active.seatIndex
        }
        return match.seats.firstOrNull { it.kind == PlayerKind.HUMAN && !isOtherDeviceHumanSeat(it) }?.seatIndex
            ?: match.activeSeatIndex
    }

    fun isLocalHumansTurn(match: MatchState): Boolean {
        if (match.status != MatchStatus.IN_PROGRESS) return false
        if (match.activePlayerSeat.kind != PlayerKind.HUMAN) return false
        if (match.activePlayerSeat.playerId.startsWith("web-")) return false
        if (liveSessionFor(match) != null || isActiveFirebaseCloudMatch()) {
            val mySeat = FirebaseSessionCoordinator.resolveLocalSeatIndex(
                room = _uiState.value.activeFirebaseRoom,
                match = match,
                localUid = authenticatedUid,
                localPeerId = _uiState.value.profile.publicKeyHex
            )
            return mySeat == match.activeSeatIndex
        }
        if (isRemoteTurnExchangeMode()) {
            return resolveLocalRemoteSeatIndex(match) == match.activeSeatIndex
        }
        if (isOtherDeviceHumanSeat(match.activePlayerSeat)) return false
        return true
    }

    fun canDropTileAt(coord: Coord): Boolean {
        val match = _uiState.value.activeMatch ?: return false
        if (!isLocalHumansTurn(match)) return false
        if (match.board.isBlocked(coord)) return false
        if (match.board.tileAt(coord) != null) return false
        val currentDrafts = _uiState.value.draftPlacements
        if (currentDrafts.any { it.coord == coord }) return false
        return isCollinearWithDrafts(currentDrafts, coord)
    }

    fun placeRackTileAtCoord(tile: Tile, coord: Coord, advanceCursor: Boolean = false) {
        val match = _uiState.value.activeMatch ?: return
        if (!isLocalHumansTurn(match)) {
            postStatus(res().getString(R.string.status_wait_for_turn, match.activePlayerSeat.displayName))
            return
        }
        if (match.board.isBlocked(coord)) {
            postStatus(res().getString(R.string.err_move_square_blocked))
            return
        }
        if (match.board.tileAt(coord) != null) return
        val currentDrafts = _uiState.value.draftPlacements
        if (currentDrafts.any { it.coord == coord || it.tile.id == tile.id }) return

        // Item #12: Disallow playing letters in two directions (must stay on a single row or single column)
        if (!isCollinearWithDrafts(currentDrafts, coord)) {
            postStatus(res().getString(R.string.status_single_line_only))
            return
        }

        if (tile.isBlank) {
            _uiState.value = _uiState.value.copy(pendingBlankCoord = coord to tile)
            return
        }
        addDraftPlacement(DraftPlacement(coord, tile), advanceCursor)
    }

    fun assignPendingBlankSymbol(symbol: String) {
        val (coord, tile) = _uiState.value.pendingBlankCoord ?: return
        _uiState.value = _uiState.value.copy(pendingBlankCoord = null)
        addDraftPlacement(DraftPlacement(coord, tile, assignedBlankSymbol = symbol), advanceCursor = true)
    }

    /** Closes the blank picker without choosing a letter: the blank stays on the rack. */
    fun cancelPendingBlank() {
        _uiState.value = _uiState.value.copy(pendingBlankCoord = null)
    }

    fun recallDraftTiles() {
        val match = _uiState.value.activeMatch
        val drafts = _uiState.value.draftPlacements
        val startCoord = if (drafts.isEmpty()) {
            _uiState.value.selectedCursor
        } else if (drafts.size == 1 || match == null) {
            drafts.first().coord
        } else {
            val axis = lockedDraftAxis(drafts) ?: _uiState.value.cursorAxis
            val wraps = if (axis == Axis.HORIZONTAL) match.board.topology.wrapHorizontal else match.board.topology.wrapVertical
            if (wraps) {
                drafts.first().coord
            } else if (axis == Axis.HORIZONTAL) {
                drafts.minBy { it.coord.x }.coord
            } else {
                drafts.minBy { it.coord.y }.coord
            }
        }
        val sortedMatch = match?.let { applyActiveRackSortIfNeeded(it) }
        _uiState.value = _uiState.value.copy(
            activeMatch = sortedMatch,
            draftPlacements = emptyList(),
            draftBlankExchanges = emptyList(),
            selectedCursor = startCoord,
            selectedRackTileId = null,
            livePreview = null,
            pendingAmbiguousLoop = null,
            statusMessage = null
        )
    }

    /**
     * Executes a draft "Steal the Blank" swap on [coord] during the active turn if the ruleset
     * allows it and the local player holds a matching non-blank letter tile in their rack.
     */
    fun stealBlankAt(coord: Coord): Boolean {
        val match = _uiState.value.activeMatch ?: return false
        if (!match.ruleset.allowStealBlank || !isLocalHumansTurn(match)) return false
        val seat = match.activeSeatIndex
        val baseRack = match.racks[seat] ?: return false
        val currentExchanges = _uiState.value.draftBlankExchanges
        if (currentExchanges.any { it.boardCoord == coord }) return false
        val (effectiveBoard, effectiveRack) = MatchEngine.applyBlankExchanges(match.board, baseRack, currentExchanges)
            ?: return false
        val placed = effectiveBoard.tileAt(coord) ?: return false
        val needed = placed.tile.assignedBlankSymbol?.takeIf { placed.tile.isBlank && it.isNotEmpty() } ?: return false
        val draftedTileIds = _uiState.value.draftPlacements.map { it.tile.id }.toSet()
        val matchingTile = effectiveRack.firstOrNull {
            !it.isBlank && it.id !in draftedTileIds && it.symbol.equals(needed, ignoreCase = true)
        } ?: return false
        val nextExchanges = currentExchanges + BlankExchange(coord, matchingTile.id)
        val drafts = _uiState.value.draftPlacements
        val preview = computePreview(match, drafts, blankExchanges = nextExchanges)
        _uiState.value = _uiState.value.copy(
            draftBlankExchanges = nextExchanges,
            livePreview = preview,
            statusMessage = res().getString(R.string.steal_blank_reclaimed_status, needed)
        )
        if (sfxEnabled()) GameSoundEffects.playTileTap()
        return true
    }

    /**
     * Moves [draggedTileId] to the slot occupied by [targetTileId] in the local player's Rack.
     */
    fun reorderActiveRackTile(draggedTileId: Int, targetTileId: Int) {
        if (draggedTileId == targetTileId) return
        val match = _uiState.value.activeMatch ?: return
        val seat = visibleLocalSeatIndex(match)
        val rack = match.racks[seat]?.toMutableList() ?: return
        val fromIdx = rack.indexOfFirst { it.id == draggedTileId }
        val toIdx = rack.indexOfFirst { it.id == targetTileId }
        if (fromIdx < 0 || toIdx < 0 || fromIdx == toIdx) return
        val moved = rack.removeAt(fromIdx)
        rack.add(toIdx, moved)
        val updatedRacks = match.racks.toMutableMap().apply { put(seat, rack) }
        _uiState.value = _uiState.value.copy(
            activeMatch = match.copy(racks = updatedRacks)
        )
    }

    /**
     * Randomly shuffles the local player's Rack display order (cosmetic only; tiles unchanged).
     */
    fun shuffleActiveRack() {
        val match = _uiState.value.activeMatch ?: return
        val seat = visibleLocalSeatIndex(match)
        val rack = match.racks[seat] ?: return
        if (rack.size <= 1) return
        val shuffled = rack.shuffled(Random.Default)
        val updatedRacks = match.racks.toMutableMap().apply { put(seat, shuffled) }
        _uiState.value = _uiState.value.copy(
            activeMatch = match.copy(racks = updatedRacks),
            rackSortMode = RackSortMode.SHUFFLE
        )
    }

    /**
     * Cycles rack sort modes (Shuffle -> A-Z -> High Points -> Vowels First) for the local player's rack.
     */
    fun cycleRackSort() {
        val match = _uiState.value.activeMatch ?: return
        val seat = visibleLocalSeatIndex(match)
        val rack = match.racks[seat] ?: return
        if (rack.size <= 1) return
        val nextMode = _uiState.value.rackSortMode.next()
        val sorted = RackSorter.sort(rack, nextMode, Random.Default)
        val updatedRacks = match.racks.toMutableMap().apply { put(seat, sorted) }
        _uiState.value = _uiState.value.copy(
            activeMatch = match.copy(racks = updatedRacks),
            rackSortMode = nextMode
        )
    }

    /**
     * When a deterministic [RackSortMode] (`ALPHABETICAL`, `HIGH_POINTS`, or `VOWELS_FIRST`) is
     * selected, keeps the local player's rack sorted as new tiles are drawn or played/draft tiles
     * are returned. Leaves racks untouched in `SHUFFLE` mode.
     */
    private fun applyActiveRackSortIfNeeded(
        state: MatchState,
        mode: RackSortMode = _uiState.value.rackSortMode,
        extraLocalSeats: Set<Int> = emptySet()
    ): MatchState {
        if (!mode.isDeterministic) return state
        val singleLocalSeat = liveSessionFor(state) != null || isActiveFirebaseCloudMatch() || isRemoteTurnExchangeMode()
        val visibleSeat = visibleLocalSeatIndex(state)
        val seatsToSort = buildSet {
            add(visibleSeat)
            if (!singleLocalSeat) {
                for (seatIdx in extraLocalSeats) {
                    val seat = state.seats.getOrNull(seatIdx)
                    if (seat != null && seat.kind == PlayerKind.HUMAN && !isOtherDeviceHumanSeat(seat)) {
                        add(seatIdx)
                    }
                }
            }
        }
        var updatedRacks: MutableMap<Int, List<Tile>>? = null
        for (seatIdx in seatsToSort) {
            val rack = state.racks[seatIdx] ?: continue
            val sorted = RackSorter.sortIfAuto(rack, mode)
            if (sorted != rack) {
                if (updatedRacks == null) updatedRacks = state.racks.toMutableMap()
                updatedRacks[seatIdx] = sorted
            }
        }
        return if (updatedRacks != null) state.copy(racks = updatedRacks) else state
    }

    private fun isCollinearWithDrafts(drafts: List<DraftPlacement>, candidate: Coord): Boolean {
        if (drafts.isEmpty()) return true
        val first = drafts.first().coord
        if (drafts.size == 1) {
            return candidate.x == first.x || candidate.y == first.y
        }
        val allSameRow = drafts.all { it.coord.y == first.y }
        return if (allSameRow) candidate.y == first.y else candidate.x == first.x
    }

    private fun lockedDraftAxis(drafts: List<DraftPlacement>): Axis? {
        if (drafts.size < 2) return null
        val first = drafts.first().coord
        return if (drafts.all { it.coord.y == first.y }) Axis.HORIZONTAL else Axis.VERTICAL
    }

    private fun sfxEnabled(): Boolean = _uiState.value.accessibilitySettings.enableSoundEffects

    private fun addDraftPlacement(draft: DraftPlacement, advanceCursor: Boolean) {
        val match = _uiState.value.activeMatch ?: return
        val updatedDrafts = _uiState.value.draftPlacements + draft
        val effectiveAxis = lockedDraftAxis(updatedDrafts) ?: _uiState.value.cursorAxis
        val inferredStepDir = if (updatedDrafts.size == 2) {
            val a = updatedDrafts[0].coord
            val b = updatedDrafts[1].coord
            val goingBack = if (effectiveAxis == Axis.HORIZONTAL) b.x < a.x else b.y < a.y
            sanitizeStepDir(match.ruleset, effectiveAxis, if (goingBack) -1 else 1)
        } else {
            sanitizeStepDir(match.ruleset, effectiveAxis, _uiState.value.cursorStepDir)
        }
        val nextCursor = if (advanceCursor) {
            findNextEmptyCursor(match.board, updatedDrafts, draft.coord, effectiveAxis, inferredStepDir)
        } else {
            _uiState.value.selectedCursor
        }
        val preview = computePreview(match, updatedDrafts)
        _uiState.value = _uiState.value.copy(
            draftPlacements = updatedDrafts,
            selectedCursor = nextCursor,
            cursorAxis = effectiveAxis,
            cursorStepDir = inferredStepDir,
            livePreview = preview,
            statusMessage = null
        )
        if (sfxEnabled()) GameSoundEffects.playTileTap()
    }

    private fun findNextEmptyCursor(
        board: Board,
        drafts: List<DraftPlacement>,
        from: Coord,
        axis: Axis,
        stepDir: Int = 1
    ): Coord? {
        val draftCoords = drafts.map { it.coord }.toSet()
        var probe: Coord? = from
        repeat(if (axis == Axis.HORIZONTAL) board.width else board.height) {
            val next = board.topology.step(probe ?: return from, axis, stepDir, board.width, board.height)
            if (next == null || board.isBlocked(next)) {
                return from
            }
            probe = next
            if (board.tileAt(next) == null && next !in draftCoords) {
                return next
            }
        }
        return from
    }

    private fun computePreview(
        match: MatchState,
        drafts: List<DraftPlacement>,
        loopChoices: Map<String, Int> = emptyMap(),
        blankExchanges: List<BlankExchange> = _uiState.value.draftBlankExchanges
    ): MatchEngine.MovePreviewResult? {
        val lex = activeLexicon ?: return null
        if (drafts.isEmpty()) return null
        val action = TurnAction.PlayWords(
            placements = drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) },
            chosenLoopStarts = loopChoices,
            blankExchanges = blankExchanges
        )
        val previewState = if (match.ruleset.mysteryBonusSquares) {
            match.copy(board = AiPlayerEngine.maskUnrevealedMysteryBonuses(match.board))
        } else {
            match
        }
        return MatchEngine.previewPlay(previewState, match.activeSeatIndex, action, lex)
    }

    fun submitDraftPlay(chosenLoopStarts: Map<String, Int> = emptyMap()) {
        synchronized(hostStateLock) {
            val match = _uiState.value.activeMatch ?: return
            if (!isLocalHumansTurn(match)) return
            val lex = activeLexicon ?: return
            val drafts = _uiState.value.draftPlacements
            if (drafts.isEmpty()) return
            val exchanges = _uiState.value.draftBlankExchanges

            val action = TurnAction.PlayWords(
                placements = drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) },
                chosenLoopStarts = chosenLoopStarts,
                blankExchanges = exchanges
            )
            val preview = MatchEngine.previewPlay(match, match.activeSeatIndex, action, lex)
            when (preview) {
                is MatchEngine.MovePreviewResult.AmbiguousCyclicLoop -> {
                    _uiState.value = _uiState.value.copy(pendingAmbiguousLoop = preview)
                    return
                }
                is MatchEngine.MovePreviewResult.Invalid -> {
                    if (sfxEnabled()) GameSoundEffects.playInvalidMove()
                    postStatus(AppLocalization.invalidMoveMessage(res(), preview))
                    return
                }
                is MatchEngine.MovePreviewResult.Valid -> {
                    if (sfxEnabled()) {
                        if (preview.fullRackBonusAwarded > 0) {
                            GameSoundEffects.playBingoFanfare()
                        } else {
                            GameSoundEffects.playWordScored(preview.totalScore >= 30)
                        }
                    }
                    val liveSession = liveSessionFor(match)
                    if (liveSession != null) {
                        liveSession.submitLocalPlayWords(match.activeSeatIndex, action)
                        _uiState.value = _uiState.value.copy(
                            draftPlacements = emptyList(),
                            draftBlankExchanges = emptyList(),
                            livePreview = null,
                            pendingAmbiguousLoop = null
                        )
                        return
                    }
                    if (isSoloVsAiMatch(match)) {
                        soloHumanTurnSnapshots.add(
                            MatchCoach.HumanTurnSnapshot(
                                turnNumber = match.turnNumber,
                                stateBeforeTurn = match,
                                humanSeatIndex = match.activeSeatIndex,
                                actualScore = preview.totalScore,
                                actualWords = preview.formedWords.map { it.word },
                                actualAction = action
                            )
                        )
                    }
                    val drawn = drawFromLocalBag(drafts.size)
                    val updated = MatchEngine.applyPlayWords(match, match.activeSeatIndex, action, lex, drawn)
                    onLocalMatchUpdated(updated)
                }
            }
        }
    }

    fun passTurn() {
        synchronized(hostStateLock) {
            val match = _uiState.value.activeMatch ?: return
            if (!isLocalHumansTurn(match)) return
            val liveSession = liveSessionFor(match)
            if (liveSession != null) {
                liveSession.submitLocalPass(match.activeSeatIndex)
                return
            }
            // Passing on a going-out play only accepts it and ends the match: not a turn to coach.
            if (isSoloVsAiMatch(match) && !MatchEngine.isGoingOutChallengePending(match)) {
                soloHumanTurnSnapshots.add(
                    MatchCoach.HumanTurnSnapshot(
                        turnNumber = match.turnNumber,
                        stateBeforeTurn = match,
                        humanSeatIndex = match.activeSeatIndex,
                        actualScore = 0,
                        actualWords = emptyList(),
                        actualAction = TurnAction.Pass
                    )
                )
            }
            onLocalMatchUpdated(MatchEngine.applyPass(match, match.activeSeatIndex))
        }
    }

    /**
     * Whether a rack tile can be picked for a swap. In a peer-to-peer match a blank taken back from the
     * board can't return to the bag; picking one posts why.
     */
    fun canPickTileForSwap(tileId: Int): Boolean {
        val match = _uiState.value.activeMatch ?: return true
        val session = liveSessionFor(match)
        if (session == null || session.canSwapTile(match.activeSeatIndex, tileId)) return true
        postStatus(res().getString(R.string.status_p2p_swap_reclaimed_blank))
        return false
    }

    fun swapAllOrSelectedTiles(tileIds: List<Int>) {
        synchronized(hostStateLock) {
            val match = _uiState.value.activeMatch ?: return
            if (!isLocalHumansTurn(match)) return
            if (tileIds.isEmpty()) return
            // The bag must hold a replacement for every tile handed back.
            val tilesNeeded = maxOf(match.ruleset.minBagSizeForSwap, tileIds.size)
            if (match.remainingBagCount < tilesNeeded) {
                if (sfxEnabled()) GameSoundEffects.playInvalidMove()
                postStatus(res().getString(R.string.status_min_bag_for_swap, tilesNeeded))
                return
            }
            val session = liveSessionFor(match)
            if (session != null) {
                if (tileIds.any { !session.canSwapTile(match.activeSeatIndex, it) }) {
                    if (sfxEnabled()) GameSoundEffects.playInvalidMove()
                    postStatus(res().getString(R.string.status_p2p_swap_reclaimed_blank))
                    return
                }
                try {
                    session.submitLocalTileSwap(match.activeSeatIndex, tileIds)
                } catch (e: IllegalArgumentException) {
                    if (sfxEnabled()) GameSoundEffects.playInvalidMove()
                    postStatus(e.message ?: res().getString(R.string.status_p2p_swap_reclaimed_blank))
                }
                return
            }
            val rack = match.racks[match.activeSeatIndex].orEmpty()
            if (tileIds.any { id -> rack.none { it.id == id } }) return
            if (isSoloVsAiMatch(match)) {
                soloHumanTurnSnapshots.add(
                    MatchCoach.HumanTurnSnapshot(
                        turnNumber = match.turnNumber,
                        stateBeforeTurn = match,
                        humanSeatIndex = match.activeSeatIndex,
                        actualScore = 0,
                        actualWords = emptyList(),
                        actualAction = TurnAction.TileSwap(tileIds)
                    )
                )
            }
            val returned = rack.filter { it.id in tileIds }
            localBagTiles = ArrayDeque(shuffleBagAfterSwap(match, returned))
            val replacements = drawFromLocalBag(returned.size)
            onLocalMatchUpdated(MatchEngine.applyTileSwap(match, match.activeSeatIndex, tileIds, replacements))
        }
    }

    fun resignActiveSeat() {
        synchronized(hostStateLock) {
            val match = _uiState.value.activeMatch ?: return
            val liveSession = liveSessionFor(match)
            if (liveSession != null) {
                liveSession.submitLocalResign(visibleLocalSeatIndex(match))
                return
            }
            val seatToResign = if (isRemoteTurnExchangeMode() || isActiveFirebaseCloudMatch()) {
                visibleLocalSeatIndex(match)
            } else {
                match.activeSeatIndex
            }
            onLocalMatchUpdated(MatchEngine.applyResign(match, seatToResign))
        }
    }

    fun proposeMidMatchOverride(word: String, isBan: Boolean) {
        synchronized(hostStateLock) {
            val match = _uiState.value.activeMatch ?: return
            val lex = activeLexicon ?: return
            if (match.ruleset.overrideLock) {
                postStatus(res().getString(R.string.status_override_locked))
                return
            }
            val liveSession = liveSessionFor(match)
            if (liveSession != null) {
                liveSession.proposeMidMatchWordOverride(UUID.randomUUID().toString(), word, isBan)
                return
            }
            // In local mode, unanimous approval applies immediately
            val humanIds = match.seats.filter { it.kind == PlayerKind.HUMAN }.map { it.playerId }.toSet()
            val proposal = MatchEngine.OverrideProposal(
                proposalId = UUID.randomUUID().toString(),
                word = word,
                isBan = isBan,
                proposedByPlayerId = _uiState.value.profile.publicKeyHex,
                approvals = humanIds
            )
            val updated = MatchEngine.applyApprovedWordOverride(match, proposal, lex)
            _uiState.value = _uiState.value.copy(
                activeMatch = updated,
                statusMessage = if (isBan) res().getString(R.string.status_word_banned, word)
                else res().getString(R.string.status_word_added, word)
            )
            persistCurrentMatch(updated)
            bumpWebStateVersion()
        }
    }

    /**
     * Requests switching a human player between This Device / Same Room / Remote mid-match.
     * Enforces at least 1 human player on This Device, freezes Elo, and requires approval
     * (with veto right) from any Remote / Same Room human players when present.
     */
    fun proposeMidMatchSeatScopeChange(targetSeatIndex: Int, newScope: SeatControlScope) {
        synchronized(hostStateLock) {
            val match = _uiState.value.activeMatch ?: return
            val targetSeat = match.seats.getOrNull(targetSeatIndex) ?: return
            if (targetSeat.kind != PlayerKind.HUMAN) return

            val simulatedSeats = match.seats.map { seat ->
                if (seat.seatIndex == targetSeatIndex) seat.copy(controlScope = newScope) else seat
            }
            val remainingLocalHumans = simulatedSeats.count {
                it.kind == PlayerKind.HUMAN && it.controlScope == SeatControlScope.THIS_DEVICE
            }
            if (remainingLocalHumans < 1) {
                postStatus(res().getString(R.string.seat_switch_min_one_local_error))
                return
            }

            val proposerSeat = match.seats.firstOrNull {
                it.kind == PlayerKind.HUMAN && it.controlScope == SeatControlScope.THIS_DEVICE
            }?.seatIndex ?: 0
            val proposalId = UUID.randomUUID().toString()

            val liveSession = liveSessionFor(match)
            if (liveSession != null) {
                liveSession.proposeMidMatchSeatScopeChange(
                    proposalId = proposalId,
                    targetSeatIndex = targetSeatIndex,
                    newScope = newScope,
                    proposerSeatIndex = proposerSeat
                )
                postStatus(res().getString(R.string.seat_switch_proposal_sent))
                return
            }

            // Local/async match: if another human is Remote or Same Room, create a pending proposal they can veto!
            val otherNonLocalHumans = match.seats.filter {
                it.kind == PlayerKind.HUMAN &&
                    it.seatIndex != proposerSeat &&
                    it.controlScope != SeatControlScope.THIS_DEVICE
            }
            if (otherNonLocalHumans.isEmpty()) {
                val updated = MatchEngine.applySeatScopeChange(match, targetSeatIndex, newScope)
                _uiState.value = _uiState.value.copy(
                    activeMatch = updated,
                    statusMessage = res().getString(R.string.seat_switch_applied_elo_frozen, targetSeat.displayName)
                )
                persistCurrentMatch(updated)
                bumpWebStateVersion()
            } else {
                val proposal = SeatChangeProposal(
                    proposalId = proposalId,
                    targetSeatIndex = targetSeatIndex,
                    newScope = newScope,
                    proposerSeatIndex = proposerSeat,
                    approvedBySeats = setOf(proposerSeat)
                )
                val updated = match.copy(pendingSeatChangeProposal = proposal)
                _uiState.value = _uiState.value.copy(
                    activeMatch = updated,
                    statusMessage = res().getString(R.string.seat_switch_proposal_sent)
                )
                persistCurrentMatch(updated)
                bumpWebStateVersion()
            }
        }
    }

    fun voteOnSeatScopeChange(approve: Boolean, voterSeatIndex: Int? = null) {
        synchronized(hostStateLock) {
            val match = _uiState.value.activeMatch ?: return
            val proposal = match.pendingSeatChangeProposal ?: return
            val voter = voterSeatIndex
                ?: localRemoteSeatByMatchId[match.matchId]
                ?: match.seats.firstOrNull {
                    it.kind == PlayerKind.HUMAN && it.controlScope != SeatControlScope.THIS_DEVICE
                }?.seatIndex
                ?: 0

            val liveSession = liveSessionFor(match)
            if (liveSession != null) {
                liveSession.voteOnSeatScopeChange(proposal.proposalId, voter, approve)
                return
            }

            if (!approve) {
                val vetoed = match.copy(
                    pendingSeatChangeProposal = proposal.copy(vetoedBySeat = voter)
                )
                val vetoerName = match.seats.getOrNull(voter)?.displayName ?: "Player"
                _uiState.value = _uiState.value.copy(
                    activeMatch = vetoed,
                    statusMessage = res().getString(R.string.seat_switch_vetoed_status, vetoerName)
                )
                persistCurrentMatch(vetoed)
                bumpWebStateVersion()
            } else {
                val updated = MatchEngine.applySeatScopeChange(match, proposal.targetSeatIndex, proposal.newScope)
                val targetName = match.seats.getOrNull(proposal.targetSeatIndex)?.displayName ?: "Player"
                _uiState.value = _uiState.value.copy(
                    activeMatch = updated,
                    statusMessage = res().getString(R.string.seat_switch_applied_elo_frozen, targetName)
                )
                persistCurrentMatch(updated)
                bumpWebStateVersion()
            }
        }
    }

    fun dismissSeatScopeProposal() {
        synchronized(hostStateLock) {
            val match = _uiState.value.activeMatch ?: return
            if (match.pendingSeatChangeProposal == null) return
            val updated = match.copy(pendingSeatChangeProposal = null)
            _uiState.value = _uiState.value.copy(activeMatch = updated)
            persistCurrentMatch(updated)
        }
    }

    fun dismissHandoffScreen() {
        _uiState.value = _uiState.value.copy(handoffSeatName = null)
    }

    private fun onLocalMatchUpdated(rawUpdated: MatchState) {
        val prev = _uiState.value.activeMatch
        val extraSeats = setOfNotNull(prev?.activeSeatIndex, prev?.pendingChallenge?.moverSeatIndex)
        val updated = applyActiveRackSortIfNeeded(rawUpdated, extraLocalSeats = extraSeats)
        val freshCommentary = maybeGenerateAiCommentary(prev, updated)
        if (freshCommentary != null) {
            latestWebCommentary = freshCommentary
        } else if (updated.status == MatchStatus.FINISHED) {
            latestWebCommentary = null
        }
        val nextCommentary = when {
            !_uiState.value.accessibilitySettings.enableAiMessages -> null
            freshCommentary != null -> freshCommentary
            updated.status == MatchStatus.FINISHED -> null
            else -> _uiState.value.aiCommentary
        }
        val isCloudAsync = isActiveFirebaseCloudMatch()
        val isRemoteExchange = isRemoteTurnExchangeMode()
        val localHumans = updated.seats.count { it.kind == PlayerKind.HUMAN && !it.playerId.startsWith("web-") }
        val showHandoff = !isCloudAsync &&
            !isRemoteExchange &&
            updated.status == MatchStatus.IN_PROGRESS &&
            updated.activePlayerSeat.kind == PlayerKind.HUMAN &&
            !updated.activePlayerSeat.playerId.startsWith("web-") &&
            localHumans > 1
        _uiState.value = _uiState.value.copy(
            activeMatch = updated,
            draftPlacements = emptyList(),
            draftBlankExchanges = emptyList(),
            livePreview = null,
            pendingAmbiguousLoop = null,
            activeHint = null,
            hintLoading = false,
            aiCommentary = nextCommentary,
            handoffSeatName = if (showHandoff) updated.activePlayerSeat.displayName else null
        )
        bumpWebStateVersion()
        broadcastLiveTurnStateSync()
        val activeFbRoom = _uiState.value.activeFirebaseRoom
        val awaitingCloudPlayers = isAwaitingCloudPlayers(updated)
        if (isCloudAsync && activeFbRoom != null && !awaitingCloudPlayers) {
            firebaseCoordinator.publishCloudMatchState(
                room = activeFbRoom,
                state = updated,
                remainingBagTiles = localBagTiles.toList(),
                initialBagTiles = currentMatchInitialBag
            )
        }
        if (updated.status == MatchStatus.FINISHED) {
            clockTickerJob?.cancel()
            clockTickerJob = null
            removeSavedMatchSlot(updated.matchId)
            storage.recordCompletedMatch(
                state = updated,
                initialBagTiles = currentMatchInitialBag,
                isReplay = _uiState.value.isReplayingSameTiles,
                usedHints = _uiState.value.usedHintsInActiveMatch,
                cloudRoomId = activeFbRoom?.id
            )
            val tookHint = updated.matchId in _uiState.value.hintedMatchIds
            val dailyIso = activeDailyIsoDate
            if (dailyIso != null) {
                val humanScore = updated.scores[0] ?: 0
                val nextProgress = storage.recordDailyCompletion(dailyIso, humanScore, tookHint)
                activeDailyIsoDate = null
                _uiState.value = _uiState.value.copy(dailyProgress = nextProgress)
            } else if (updated.seats.size == 1) {
                val soloScore = updated.scores[0] ?: 0
                val nextProgress = storage.recordSolitaireScore(soloScore, tookHint)
                _uiState.value = _uiState.value.copy(dailyProgress = nextProgress)
            }
            refreshHistoryAndStats()
            recordMatchAchievements(updated)
            launchPostGameCoaching(updated)
            syncCloudBackupNow(showStatus = false)
        } else {
            if (prev != null && prev.activeSeatIndex != updated.activeSeatIndex && isLocalHumansTurn(updated) && sfxEnabled()) {
                GameSoundEffects.playTurnReady()
            }
            if (!isCloudAsync || awaitingCloudPlayers) {
                persistCurrentMatch(updated)
            }
            ensureClockTickerRunning()
            maybeTriggerAiTurn()
        }
    }

    private fun launchPostGameCoaching(finished: MatchState) {
        if (!isSoloVsAiMatch(finished) || soloHumanTurnSnapshots.isEmpty()) return
        val lex = activeLexicon ?: return
        val snapshotsCopy = soloHumanTurnSnapshots.toList()
        val matchId = finished.matchId
        val activeSymbols = LanguageRegistry.resolveTileDistribution(finished.ruleset).nonBlankSymbols
        _uiState.value = _uiState.value.copy(
            coachingLoading = true,
            missedPlayCoaching = null,
            missedPlaysCoaching = emptyList(),
            coachingEvaluatedMatchId = null
        )
        val requestedMode = _uiState.value.coachMode
        viewModelScope.launch {
            val highlights = withContext(Dispatchers.Default) {
                MatchCoach.findTopMissedPlays(
                    snapshots = snapshotsCopy,
                    lexicon = lex,
                    activeSymbols = activeSymbols,
                    maxResults = 3,
                    coachMode = requestedMode
                )
            }
            if (highlights.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    storage.attachMissedPlaysToHistory(matchId, highlights)
                }
            }
            val refreshedHistory = withContext(Dispatchers.IO) { storage.loadHistory() }
            if (_uiState.value.activeMatch?.matchId == matchId) {
                _uiState.value = _uiState.value.copy(
                    coachingLoading = false,
                    missedPlayCoaching = highlights.firstOrNull(),
                    missedPlaysCoaching = highlights,
                    coachingEvaluatedMatchId = matchId,
                    matchHistory = refreshedHistory
                )
            } else {
                _uiState.value = _uiState.value.copy(matchHistory = refreshedHistory)
            }
        }
    }

    private fun ensureClockTickerRunning() {
        val match = _uiState.value.activeMatch
        if (match == null || match.status != MatchStatus.IN_PROGRESS || match.ruleset.matchClock.mode == MatchClockMode.NONE) {
            clockTickerJob?.cancel()
            clockTickerJob = null
            return
        }
        if (clockTickerJob?.isActive == true) return
        clockTickerJob = viewModelScope.launch {
            while (isActive) {
                delay(1_000L)
                var stopTicker = false
                synchronized(hostStateLock) {
                    val state = _uiState.value
                    val current = state.activeMatch
                    if (liveSessionFor(current) != null) return@synchronized
                    if (current == null || current.status != MatchStatus.IN_PROGRESS || current.ruleset.matchClock.mode == MatchClockMode.NONE) {
                        stopTicker = true
                        return@synchronized
                    }
                    // Pause clock during pass-and-play privacy handoff, AI thinking, or accessibility confirmation/recap dialogs
                    if (state.handoffSeatName != null || current.activePlayerSeat.kind == PlayerKind.AI || accessibilityDialogClockPaused) {
                        return@synchronized
                    }
                    val prevSeat = current.activePlayerSeat
                    // The opponent's own device runs their clock when turns are sent between devices.
                    if ((isRemoteTurnExchangeMode() || isActiveFirebaseCloudMatch()) && !isLocalHumansTurn(current)) {
                        return@synchronized
                    }
                    val ticked = MatchEngine.tickClock(current, 1_000L)
                    if (ticked === current) return@synchronized

                    val turnAdvanced = ticked.status == MatchStatus.IN_PROGRESS && ticked.turnNumber > current.turnNumber
                    val seatForfeited = prevSeat.seatIndex in ticked.resignedSeats && prevSeat.seatIndex !in current.resignedSeats
                    val matchForfeited = ticked.status == MatchStatus.FINISHED && ticked.endCode == MatchEndCode.CLOCK_EXPIRED
                    val clockStatusMsg = when {
                        matchForfeited || seatForfeited -> res().getString(R.string.status_clock_forfeit, prevSeat.displayName)
                        turnAdvanced -> res().getString(R.string.status_clock_turn_expired, prevSeat.displayName)
                        else -> state.statusMessage
                    }
                    if (turnAdvanced || ticked.status == MatchStatus.FINISHED) {
                        // Running out of time is a turn like any other: it is saved, sent and answered the same way.
                        _uiState.value = state.copy(statusMessage = clockStatusMsg)
                        onLocalMatchUpdated(ticked)
                        stopTicker = ticked.status == MatchStatus.FINISHED
                        return@synchronized
                    }
                    _uiState.value = state.copy(activeMatch = ticked, statusMessage = clockStatusMsg)
                    bumpWebStateVersion()
                    if (ticked.remainingClockMillis[prevSeat.seatIndex]?.let { (it / 1000L) % 10L == 0L } == true) {
                        persistCurrentMatch(ticked)
                    }
                }
                if (stopTicker) break
            }
        }
    }

    private fun maybeGenerateAiCommentary(prev: MatchState?, updated: MatchState): AiCommentaryMessage? {
        val webHostActive = _uiState.value.webHostRunning
        if (!_uiState.value.accessibilitySettings.enableAiMessages && !webHostActive) return null
        if (prev == null || updated.turnHistory.size <= prev.turnHistory.size) return null
        val lex = activeLexicon ?: return null
        val latest = updated.turnHistory.lastOrNull() ?: return null
        val actorSeat = updated.seats.firstOrNull { it.seatIndex == latest.seatIndex } ?: return null
        if (actorSeat.kind != PlayerKind.HUMAN) return null

        // Pick the next AI opponent clockwise from the human seat (so multi-AI games share the mic)
        val n = updated.seats.size
        val aiSeat = (1 until n)
            .map { offset -> updated.seats[(latest.seatIndex + offset) % n] }
            .firstOrNull { it.kind == PlayerKind.AI && it.seatIndex !in updated.resignedSeats }
            ?: return null

        val message = AiCommentaryEngine.reactToHumanTurn(
            prevBoard = prev.board,
            afterBoard = updated.board,
            scoresBefore = prev.scores,
            scoresAfter = updated.scores,
            ruleset = updated.ruleset,
            aiSeat = aiSeat,
            turnRecord = latest,
            lexicon = lex,
            recentTemplateIds = recentCommentaryIds,
            languageCode = activeLangCode()
        ) ?: return null

        recentCommentaryIds.addLast(message.templateId)
        while (recentCommentaryIds.size > AiCommentaryEngine.DEFAULT_RECENT_HISTORY_LIMIT) {
            recentCommentaryIds.removeFirst()
        }
        return message
    }

    private fun maybeTriggerAiTurn() {
        val match = _uiState.value.activeMatch ?: return
        val lex = activeLexicon ?: return
        if (match.status != MatchStatus.IN_PROGRESS) return
        val activeSeat = match.activePlayerSeat
        if (activeSeat.kind != PlayerKind.AI) return

        if (MatchEngine.shouldComputerChallenge(match)) {
            viewModelScope.launch {
                // Leave the play on screen for a moment, so its removal can be followed.
                delay(COMPUTER_CHALLENGE_DELAY_MS)
                synchronized(hostStateLock) {
                    val current = _uiState.value.activeMatch ?: return@launch
                    if (current.matchId != match.matchId || current.turnNumber != match.turnNumber) return@launch
                    if (!MatchEngine.shouldComputerChallenge(current)) return@launch
                    // Resolving it brings the computer's own turn up next.
                    resolveChallengeInternal(current.activeSeatIndex)
                }
            }
            return
        }

        viewModelScope.launch {
            val activeSymbols = LanguageRegistry.resolveTileDistribution(match.ruleset).nonBlankSymbols
            val action = withContext(Dispatchers.Default) {
                AiPlayerEngine.chooseTurn(
                    state = AiPlayerEngine.sanitizeStateForSeat(match, activeSeat.seatIndex),
                    seatIndex = activeSeat.seatIndex,
                    lexicon = lex,
                    tier = activeSeat.aiTier ?: 5,
                    activeSymbols = activeSymbols,
                    budgetMs = 1_800L,
                    style = activeSeat.aiStyle
                )
            }
            synchronized(hostStateLock) {
                val current = _uiState.value.activeMatch ?: return@launch
                // Another game may have been opened, or this turn already played, while the computer was thinking.
                if (current.matchId != match.matchId || current.turnNumber != match.turnNumber) return@launch
                if (current.activeSeatIndex != activeSeat.seatIndex || current.status != MatchStatus.IN_PROGRESS) return@launch
                val next = when (action) {
                    is TurnAction.PlayWords -> {
                        val drawn = drawFromLocalBag(action.placements.size)
                        MatchEngine.applyPlayWords(current, activeSeat.seatIndex, action, lex, drawn)
                    }
                    is TurnAction.TileSwap -> {
                        val rack = current.racks[activeSeat.seatIndex].orEmpty()
                        val returned = rack.filter { it.id in action.tileIds }
                        localBagTiles = ArrayDeque(shuffleBagAfterSwap(current, returned))
                        val repl = drawFromLocalBag(returned.size)
                        MatchEngine.applyTileSwap(current, activeSeat.seatIndex, action.tileIds, repl)
                    }
                    else -> MatchEngine.applyPass(current, activeSeat.seatIndex)
                }
                onLocalMatchUpdated(next)
            }
        }
    }

    // ---- Lexicon Pack Management ----

    fun refreshRemoteLexiconCatalog() {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { lexiconRepo.fetchRemoteCatalog() } }
                .onSuccess { catalog ->
                    _uiState.value = _uiState.value.copy(
                        remoteCatalog = catalog,
                        statusMessage = res().getString(R.string.status_loaded_catalog, catalog.size)
                    )
                }
                .onFailure { postStatus(res().getString(R.string.status_catalog_error, it.message.orEmpty())) }
        }
    }

    fun downloadLexiconPack(pack: DownloadablePackDescriptor) {
        viewModelScope.launch {
            postStatus(res().getString(R.string.status_downloading_pack, pack.displayName))
            runCatching { withContext(Dispatchers.IO) { lexiconRepo.downloadOpenPack(pack) } }
                .onSuccess {
                    _uiState.value = _uiState.value.copy(
                        installedLexicons = lexiconRepo.listInstalledPacks(),
                        statusMessage = res().getString(R.string.status_installed_pack, pack.displayName)
                    )
                }
                .onFailure { postStatus(res().getString(R.string.status_download_failed, it.message.orEmpty())) }
        }
    }

    fun importLocalLexicon(uri: Uri, languageCode: String, displayName: String) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { lexiconRepo.importLocalWordList(uri, languageCode, displayName) } }
                .onSuccess { ref ->
                    _uiState.value = _uiState.value.copy(
                        installedLexicons = lexiconRepo.listInstalledPacks(),
                        statusMessage = res().getString(R.string.status_imported_lexicon, ref.displayName, ref.sha256.take(10))
                    )
                }
                .onFailure { postStatus(res().getString(R.string.status_import_failed, it.message.orEmpty())) }
        }
    }

    private fun drawFromLocalBag(count: Int): List<Tile> = buildList {
        repeat(minOf(count, localBagTiles.size)) {
            add(localBagTiles.removeFirst())
        }
    }

    suspend fun lookupWordInLexicon(lexiconId: String, rawQuery: String): RackPracticeEngine.LookupResult {
        val result = practiceAndBackup.lookupWord(lexiconId, rawQuery)
        if (rawQuery.isNotBlank()) {
            recordAchievementProgress { it.copy(wordLookupsUsed = it.wordLookupsUsed + 1) }
        }
        return result
    }

    suspend fun generatePracticeChallenge(
        lexiconId: String,
        mode: RackPracticeEngine.PracticeMode = RackPracticeEngine.PracticeMode.STANDARD,
        rackSize: Int = 7,
        includeBlank: Boolean = false
    ): RackPracticeEngine.PracticeChallenge =
        practiceAndBackup.generatePracticeChallenge(lexiconId, mode, rackSize, includeBlank)

    suspend fun generateHookDrill(lexiconId: String): RackPracticeEngine.HookDrillChallenge? =
        practiceAndBackup.generateHookDrill(lexiconId)

    suspend fun generateLeaveCoachQuiz(lexiconId: String): RackPracticeEngine.LeaveCoachQuiz? =
        practiceAndBackup.generateLeaveCoachQuiz(lexiconId)

    private var pendingPracticeWordDrill: WordBankEntry? = null

    fun queuePracticeWordDrill(entry: WordBankEntry) {
        pendingPracticeWordDrill = entry
    }

    fun consumePendingPracticeWordDrill(): WordBankEntry? {
        val next = pendingPracticeWordDrill
        pendingPracticeWordDrill = null
        return next
    }

    suspend fun generatePracticeChallengeForWord(
        lexiconId: String,
        entry: WordBankEntry
    ): RackPracticeEngine.PracticeChallenge =
        practiceAndBackup.generatePracticeChallengeForWord(lexiconId, entry, _uiState.value.activeRuleset)

    suspend fun evaluatePracticeGuess(
        lexiconId: String,
        challenge: RackPracticeEngine.PracticeChallenge,
        rawGuess: String
    ): RackPracticeEngine.GuessEvaluation =
        practiceAndBackup.evaluatePracticeGuess(lexiconId, challenge, rawGuess)

    suspend fun loadCuratedStudyDeck(
        lexiconId: String,
        kind: RackPracticeEngine.CuratedDeckKind
    ): List<String> = practiceAndBackup.loadCuratedStudyDeck(lexiconId, kind)

    fun recordBlitzScore(score: Int) {
        val nextProgress = storage.recordBlitzScore(score)
        _uiState.value = _uiState.value.copy(dailyProgress = nextProgress)
        recordAchievementProgress { it.copy(bestSpeedBlitzScore = maxOf(it.bestSpeedBlitzScore, score)) }
    }

    fun toggleFavoriteMatch(matchId: String) {
        val updated = storage.toggleFavoriteMatch(matchId)
        _uiState.value = _uiState.value.copy(matchHistory = updated)
    }

    fun deleteHistoryMatch(matchId: String) {
        storage.deleteHistoryMatch(matchId)
        refreshHistoryAndStats()
        syncCloudBackupNow(showStatus = false)
    }

    /** Optional passphrase chosen before the save picker opens; used once by [exportBackupToUri]. */
    private var pendingBackupExportPassphrase: CharArray? = null

    /** Set when a restore needs the backup's passphrase; the Settings screen shows a prompt. */
    data class BackupPassphrasePrompt(val uri: Uri, val wrongPassphrase: Boolean = false)

    private val _backupPassphrasePrompt = MutableStateFlow<BackupPassphrasePrompt?>(null)
    val backupPassphrasePrompt: StateFlow<BackupPassphrasePrompt?> = _backupPassphrasePrompt.asStateFlow()

    /**
     * True once the user has answered the export passphrase dialog (a blank answer counts).
     * It lives only in memory, so after process death while the picker is open it is false and
     * [exportBackupToUri] refuses to write rather than guessing that a plaintext key is fine.
     */
    private var backupExportChoiceMade = false

    /** Records the answer to the export passphrase dialog; null or blank means "no passphrase". */
    fun setPendingBackupExportPassphrase(passphrase: CharArray?) {
        pendingBackupExportPassphrase?.fill('\u0000')
        pendingBackupExportPassphrase = passphrase?.takeIf { it.isNotEmpty() }
        backupExportChoiceMade = true
    }

    /** Forgets any pending export choice, e.g. when the save picker is cancelled. */
    fun clearPendingBackupExport() {
        pendingBackupExportPassphrase?.fill('\u0000')
        pendingBackupExportPassphrase = null
        backupExportChoiceMade = false
    }

    fun exportBackupToUri(uri: Uri) {
        val passphrase = pendingBackupExportPassphrase
        val choiceMade = backupExportChoiceMade
        pendingBackupExportPassphrase = null
        backupExportChoiceMade = false
        if (!choiceMade) {
            // The passphrase choice was lost (e.g. the app was killed while the picker was open).
            // Remove the empty file the picker created and ask the user to export again.
            viewModelScope.launch(Dispatchers.IO) {
                try { DocumentsContract.deleteDocument(getApplication<Application>().contentResolver, uri) } catch (_: Throwable) {}
            }
            postStatus(res().getString(R.string.backup_export_choice_lost))
            return
        }
        viewModelScope.launch {
            val result = try {
                practiceAndBackup.exportBackupToUri(uri, passphrase)
            } finally {
                passphrase?.fill('\u0000')
            }
            result.onSuccess { matchesWithoutReplay ->
                postStatus(
                    if (matchesWithoutReplay == 0) res().getString(R.string.backup_export_ok)
                    else res().getString(R.string.backup_export_ok_trimmed, matchesWithoutReplay)
                )
            }.onFailure { err ->
                postStatus(res().getString(R.string.backup_error, err.message ?: "IO"))
            }
        }
    }

    fun dismissBackupPassphrasePrompt() {
        _backupPassphrasePrompt.value = null
    }

    fun importBackupFromUri(uri: Uri, keyPassphrase: CharArray? = null) {
        viewModelScope.launch {
            val result = try {
                practiceAndBackup.importBackupFromUri(uri, keyPassphrase)
            } finally {
                keyPassphrase?.fill('\u0000')
            }
            when (result.exceptionOrNull()) {
                is com.competitivewords.app.data.BackupPassphraseRequiredException -> {
                    _backupPassphrasePrompt.value = BackupPassphrasePrompt(uri)
                    return@launch
                }
                is com.competitivewords.core.crypto.BackupKeyCipher.WrongPassphraseException -> {
                    _backupPassphrasePrompt.value = BackupPassphrasePrompt(uri, wrongPassphrase = true)
                    return@launch
                }
            }
            _backupPassphrasePrompt.value = null
            result.onSuccess { sections ->
                val acc = storage.loadAccessibilitySettings()
                val newRes = AppLocalization.localizedResourcesFor(getApplication(), acc.appLanguageCode)
                val prof = storage.loadOrCreateProfile(newRes.getString(R.string.label_player_default))
                val rulesets = storage.loadRulesets()
                val active = rulesets.first().let { r ->
                    if (r.lexiconRefs.isEmpty()) r.copy(lexiconRefs = _uiState.value.installedLexicons.take(1)) else r
                }
                _uiState.value = _uiState.value.copy(
                    profile = prof,
                    savedRulesets = rulesets,
                    activeRuleset = active,
                    matchHistory = storage.loadHistory(),
                    stats = storage.computeStats(prof.publicKeyHex),
                    analytics = storage.computeAnalytics(prof.publicKeyHex),
                    aiLadder = storage.computeAiLadderProgress(prof.publicKeyHex),
                    dailyProgress = storage.loadDailyProgress(),
                    achievements = storage.loadAchievements(prof.publicKeyHex).also { ev ->
                        storage.syncItemProgressWithAchievements(ev.updatedUnlockMap.keys)
                    }.items,
                    hintedMatchIds = storage.loadHintedMatchIds(),
                    duplicateStats = storage.loadDuplicateStats(),
                    growingBoardStats = storage.loadGrowingBoardStats(),
                    itemModeProgress = storage.loadItemUnlockProgress(),
                    pinnedRulesetIds = storage.loadPinnedRulesetIds(),
                    wordBank = storage.loadWordBank(),
                    networkSettings = storage.loadNetworkSettings(),
                    accessibilitySettings = acc,
                    quickPlaySettings = storage.loadQuickPlaySettings(),
                    savedMatches = storage.loadInProgressMatches(prof.publicKeyHex),
                    lobbySeats = defaultLobbySeats(prof, newRes),
                    statusMessage = newRes.getString(R.string.backup_import_ok, sections)
                )
                bumpWebStateVersion()
            }.onFailure { err ->
                postStatus(res().getString(R.string.backup_error, err.message ?: "Invalid file"))
            }
        }
    }

    fun clearLocalData(includeCustomRulesets: Boolean) {
        viewModelScope.launch {
            clockTickerJob?.cancel()
            clockTickerJob = null
            // Stop pending history-save retries first, so none can restore a match this clear deletes.
            val retries = synchronized(itemHistoryRetryJobs) { itemHistoryRetryJobs.toList() }
            retries.forEach { it.cancelAndJoin() }
            val (leftoverFiles, remainingGbSlots) = historyRetryClearLock.withLock {
                localDataGeneration.incrementAndGet()
                withContext(Dispatchers.IO) {
                    // Queued Item Mode achievement retries would write pre-clear progress back.
                    itemModeCoordinator.clearingPendingAchievementUpdates {
                        storage.clearAllLocalData(includeCustomRulesets)
                    } to growingBoardCoordinator.clearAllSavedSlots()
                }
            }
            localBagTiles.clear()
            currentMatchInitialBag = emptyList()
            soloHumanTurnSnapshots.clear()
            val prof = _uiState.value.profile
            val refreshedRulesets = storage.loadRulesets()
            val nextActiveRuleset = if (includeCustomRulesets) {
                refreshedRulesets.first().let { r ->
                    if (r.lexiconRefs.isEmpty()) r.copy(lexiconRefs = _uiState.value.installedLexicons.take(1)) else r
                }
            } else {
                _uiState.value.activeRuleset
            }
            val nextQuickPlay = storage.loadQuickPlaySettings()
            _uiState.value = _uiState.value.copy(
                savedRulesets = refreshedRulesets,
                activeRuleset = nextActiveRuleset,
                pinnedRulesetIds = storage.loadPinnedRulesetIds(),
                matchHistory = emptyList(),
                stats = PlayerStatsSummary(),
                analytics = PlayerAnalyticsEngine.AnalyticsReport(),
                aiLadder = AiLadderProgress(),
                dailyProgress = DailyChallengeProgress(),
                achievements = storage.loadAchievements(prof.publicKeyHex).items,
                hintedMatchIds = storage.loadHintedMatchIds(),
                newlyUnlockedBadges = emptyList(),
                newlyUnlockedMatchId = null,
                duplicateSession = null,
                duplicateDrafts = emptyList(),
                duplicatePreview = null,
                duplicateStats = DuplicateMatchEngine.DuplicateStatsSummary(),
                setAsideGames = emptyList(),
                growingBoardSession = null,
                growingBoardDrafts = emptyList(),
                growingBoardPreview = null,
                growingBoardBusy = false,
                savedGrowingBoardSlots = remainingGbSlots,
                growingBoardStats = GrowingBoardStatsSummary(),
                itemModeSession = null,
                itemModeDrafts = emptyList(),
                itemModeBlankExchanges = emptyList(),
                itemModePreview = null,
                itemModeBusy = false,
                itemModeProgress = com.competitivewords.core.engine.ItemUnlockProgress(),
                itemModeNewlyUnlocked = emptyList(),
                wordBank = emptyList(),
                savedMatches = emptyList(),
                activeMatch = null,
                draftPlacements = emptyList(),
                draftBlankExchanges = emptyList(),
                livePreview = null,
                quickPlaySettings = nextQuickPlay,
                statusMessage = res().getString(R.string.settings_clear_local_done)
            )
            if (leftoverFiles.isNotEmpty()) {
                // Show what is really still stored, and say the clear was partial so it can be retried.
                withContext(Dispatchers.IO) {
                    reloadLocalProgressIntoUiState(
                        res().getString(R.string.settings_clear_local_partial, leftoverFiles.size)
                    )
                }
            }
            bumpWebStateVersion()
        }
    }

    // ---- Deep-Link Ruleset Import & Curated Presets (Issues #35, #40) ----

    fun importRulesetFromDeepLink(encodedData: String): Boolean {
        if (RulesetCodec.isLegacyCode(encodedData)) {
            postStatus("This ruleset link uses an older unsupported format (CW1). Ask the sender to share a fresh link from the latest version.")
            return false
        }
        val decoded = runCatching { RulesetCodec.decode(encodedData) }.getOrNull() ?: return false
        val installed = _uiState.value.installedLexicons
        val matchedLexicons = decoded.languageCodes.mapNotNull { lang ->
            installed.firstOrNull { it.languageCode == lang }
        }.ifEmpty { installed.take(1) }
        val resolved = decoded.copy(lexiconRefs = matchedLexicons)
        saveRuleset(resolved)
        postStatus(res().getString(R.string.ruleset_deeplink_imported, resolved.name))
        return true
    }

    fun applyRulesetPreset(preset: RulesetPresets.PresetDescriptor) {
        if (preset.ruleset.isBuiltIn) {
            selectRuleset(preset.ruleset)
        } else {
            saveRuleset(preset.ruleset)
        }
    }

    // ---- Personal Word Bank (Issue #41) ----

    fun isWordBookmarked(word: String): Boolean =
        WordBankEngine.contains(_uiState.value.wordBank, word)

    fun bookmarkWord(word: String, languageCode: String? = null, bestScore: Int = 0, note: String = "") {
        val lang = languageCode
            ?: _uiState.value.activeMatch?.ruleset?.languageCodes?.firstOrNull()
            ?: _uiState.value.activeRuleset.languageCodes.firstOrNull()
            ?: "en"
        val updated = WordBankEngine.addOrUpdate(
            entries = _uiState.value.wordBank,
            word = word,
            languageCode = lang,
            bestScore = bestScore,
            note = note
        )
        storage.saveWordBank(updated)
        _uiState.value = _uiState.value.copy(wordBank = updated)
    }

    fun removeBookmarkedWord(word: String) {
        val updated = WordBankEngine.remove(_uiState.value.wordBank, word)
        storage.saveWordBank(updated)
        _uiState.value = _uiState.value.copy(wordBank = updated)
    }

    fun recordWordBankReview(word: String, remembered: Boolean) {
        val updated = WordBankEngine.recordReview(
            entries = _uiState.value.wordBank,
            word = word,
            remembered = remembered
        )
        storage.saveWordBank(updated)
        _uiState.value = _uiState.value.copy(wordBank = updated)
    }

    // ---- First-Time Onboarding (Issue #42) ----

    fun completeOnboarding() {
        storage.markOnboardingCompleted()
        _uiState.value = _uiState.value.copy(showOnboarding = false)
    }

    // ---- Duplicate Mode (Zero-Luck Tournament Variant, Issues #33, #39, #44) ----

    fun startDuplicateMatch(aiTier: Int = 6) {
        val started = duplicateCoordinator.startSession(_uiState.value.activeRuleset, aiTier)
        _uiState.value = _uiState.value.copy(
            duplicateSession = started.session,
            duplicateDrafts = emptyList(),
            duplicatePreview = null,
            duplicateLoading = false
        )
        viewModelScope.launch(Dispatchers.Default) { started.lexiconToWarm.root }
    }

    fun placeDuplicateDraft(coord: Coord, tile: Tile, assignedBlankSymbol: String?) {
        // The AI is resolving this round with the submitted draft; it can't change now.
        if (_uiState.value.duplicateLoading) return
        val session = _uiState.value.duplicateSession ?: return
        val (nextDrafts, preview) = duplicateCoordinator.placeDraft(
            session = session,
            currentDrafts = _uiState.value.duplicateDrafts,
            coord = coord,
            tile = tile,
            assignedBlankSymbol = assignedBlankSymbol
        ) ?: return
        _uiState.value = _uiState.value.copy(
            duplicateDrafts = nextDrafts,
            duplicatePreview = preview
        )
    }

    fun removeDuplicateDraftAt(coord: Coord) {
        // The AI is resolving this round with the submitted draft; it can't change now.
        if (_uiState.value.duplicateLoading) return
        val session = _uiState.value.duplicateSession ?: return
        val (nextDrafts, preview) = duplicateCoordinator.removeDraftAt(
            session = session,
            currentDrafts = _uiState.value.duplicateDrafts,
            coord = coord
        ) ?: return
        _uiState.value = _uiState.value.copy(
            duplicateDrafts = nextDrafts,
            duplicatePreview = preview
        )
    }

    fun recallDuplicateDrafts() {
        // The AI is resolving this round with the submitted draft; it can't change now.
        if (_uiState.value.duplicateLoading) return
        _uiState.value = _uiState.value.copy(
            duplicateDrafts = emptyList(),
            duplicatePreview = null
        )
    }

    fun submitDuplicateRound(isPass: Boolean) {
        val session = _uiState.value.duplicateSession ?: return
        if (session.isFinished || _uiState.value.duplicateLoading) return
        val draftsSnapshot = _uiState.value.duplicateDrafts
        _uiState.value = _uiState.value.copy(duplicateLoading = true)
        viewModelScope.launch {
            val result = duplicateCoordinator.resolveRound(session, draftsSnapshot, isPass)
            // New (or leaving) replaced the session while this round resolved: drop the stale result
            // instead of overwriting the new match and its drafts.
            if (_uiState.value.duplicateSession !== session) {
                // A final round may still have saved the finished match: show the stored totals,
                // leaving the new session, its drafts and loading state alone.
                result?.updatedStats?.let { _uiState.value = _uiState.value.copy(duplicateStats = it) }
                return@launch
            }
            if (result == null) {
                _uiState.value = _uiState.value.copy(duplicateLoading = false)
                return@launch
            }
            if (sfxEnabled() && result.outcome.humanScore > 0) {
                GameSoundEffects.playWordScored(result.outcome.humanScore >= 30)
            }
            _uiState.value = _uiState.value.copy(
                duplicateSession = result.nextSession,
                duplicateDrafts = emptyList(),
                duplicatePreview = null,
                duplicateLoading = false,
                duplicateStats = result.updatedStats ?: _uiState.value.duplicateStats
            )
        }
    }

    // ---- Growing Board Mode (No tips / No coach) ----
    // Non-Hard Mode supports all Standard multiplayer transports via LobbyScreen;
    // Hard Mode supports Free-for-All real-time multiplayer (Same Room LAN/Web/Nearby/USB + Online Humans).

    fun isGrowingBoardNetworkSession(state: AppUiState = _uiState.value): Boolean =
        state.growingBoardConnectionMode != ConnectionMode.PASS_AND_PLAY ||
            state.growingHardOnlineRoom != null ||
            state.growingHardSameRoom.isActive

    fun resolveGrowingBoardViewingSeat(
        session: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession,
        state: AppUiState = _uiState.value
    ): Int {
        if (!isGrowingBoardNetworkSession(state)) {
            return session.activeSeatIndex
        }
        session.activeSeatIndex.takeIf { it in seatsSharingThisPhone(session.seats, state) }?.let { return it }
        val bound = state.growingBoardLocalSeatIndex
        if (bound != null && bound in session.seats.indices) return bound
        val uid = authenticatedUid
        val peerId = state.profile.publicKeyHex
        session.seats.firstOrNull {
            it.kind == PlayerKind.HUMAN &&
                (matchesLocalPlayerId(it.playerId, peerId) || (uid.isNotBlank() && it.playerId == uid))
        }?.let { return it.seatIndex }
        return session.seats.firstOrNull { it.kind == PlayerKind.HUMAN }?.seatIndex ?: 0
    }

    fun isLocalGrowingBoardPlayersTurn(
        session: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession,
        state: AppUiState = _uiState.value
    ): Boolean {
        if (session.isFinished) return false
        if (session.activeSeat().kind != PlayerKind.HUMAN) return false
        if (!isGrowingBoardNetworkSession(state)) return true
        return session.activeSeatIndex == resolveGrowingBoardViewingSeat(session, state)
    }

    /**
     * In multi-device Hard Mode matches, only the authoritative host drives the 1-second decay timer
     * so guests never conflict or double-tick.
     */
    fun shouldLocalDeviceDriveGrowingBoardDecay(
        session: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession,
        state: AppUiState = _uiState.value
    ): Boolean {
        if (!session.hardModeDecay || session.isFinished) return false
        if (state.growingHardSameRoom.isActive) return state.growingHardSameRoom.isHost
        val onlineRoom = state.growingHardOnlineRoom
        if (onlineRoom != null) return onlineRoom.hostUid == authenticatedUid
        val cloudRoom = state.growingBoardActiveFirebaseRoom
        if (cloudRoom != null) return cloudRoom.hostUid == authenticatedUid
        return true
    }

    private fun isLocalGrowingHardSameRoomGuest(state: AppUiState = _uiState.value): Boolean =
        state.growingHardSameRoom.isActive && !state.growingHardSameRoom.isHost

    fun startGrowingBoardSession(
        mode: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode,
        playerCount: Int = 2,
        humanCount: Int = 1,
        aiTier: Int = _uiState.value.quickPlaySettings.aiTier,
        showAllRacks: Boolean = false,
        hardModeDecay: Boolean = false,
        decayStyle: com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle? = null
    ) {
        if (_uiState.value.growingBoardBusy) return
        if (!keepGrowingBoardSessionIfUnsaved()) return
        leaveLiveLobbyForOwnGame()
        recordAchievementProgress { it.copy(growingMatchesPlayed = it.growingMatchesPlayed + 1) }
        val ruleset = _uiState.value.activeRuleset
        val localName = _uiState.value.profile.displayName
        _uiState.value = _uiState.value.copy(
            growingBoardBusy = true,
            growingBoardConnectionMode = ConnectionMode.PASS_AND_PLAY,
            growingBoardLocalSeatIndex = null,
            growingBoardActiveFirebaseRoom = null,
            growingBoardDrafts = emptyList(),
            growingBoardBlankExchanges = emptyList(),
            growingBoardPreview = null
        )
        val soloMultiplier = _uiState.value.accessibilitySettings.soloTimerMultiplier
        val requestedDecay = com.competitivewords.core.engine.GrowingBoardEngine.resolveDecayStyle(hardModeDecay, decayStyle)
        val effectiveDecayStyle = if (
            mode == com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.SOLO &&
            requestedDecay != com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle.NONE &&
            soloMultiplier <= 0.01f
        ) {
            com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle.NONE
        } else {
            requestedDecay
        }
        val effectiveHardDecay = effectiveDecayStyle != com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle.NONE
        viewModelScope.launch(Dispatchers.Default) {
            val outcome = growingBoardCoordinator.startSession(
                mode = mode,
                baseRuleset = ruleset,
                localPlayerName = localName,
                playerCount = playerCount,
                humanCount = humanCount,
                aiTier = aiTier,
                showAllRacks = showAllRacks,
                hardModeDecay = effectiveHardDecay,
                decayStyle = effectiveDecayStyle
            )
            val adjustedSession = if (mode == com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.SOLO && effectiveHardDecay && soloMultiplier > 1.01f) {
                outcome.session.copy(
                    decaySecondsRemaining = applySoloDecaySeconds(outcome.session.decaySecondsRemaining, soloMultiplier),
                    seatDecaySeconds = outcome.session.seatDecaySeconds.mapValues { (_, sec) ->
                        applySoloDecaySeconds(sec, soloMultiplier)
                    }
                )
            } else {
                outcome.session
            }
            synchronized(gbStateLock) {
                _uiState.value = _uiState.value.copy(
                    growingBoardSession = adjustedSession,
                    growingBoardConnectionMode = ConnectionMode.PASS_AND_PLAY,
                    growingBoardLocalSeatIndex = null,
                    growingBoardActiveFirebaseRoom = null,
                    growingBoardDrafts = emptyList(),
                    growingBoardBlankExchanges = emptyList(),
                    growingBoardPreview = null,
                    growingBoardBusy = false,
                    growingBoardSaveFailed = outcome.saveFailed,
                    savedGrowingBoardSlots = outcome.savedSlots
                )
            }
        }
    }

    /** Starts a Non-Hard Growing Board match configured in the Standard Multiplayer Lobby. */
    fun startLobbyGrowingBoardMatch() {
        val state = _uiState.value
        val mode = state.connectionMode
        val gbMode = state.lobbyGrowingBoardMode
        val rawSeats = state.lobbySeats.takeIf { it.size in 2..4 } ?: defaultLobbySeats(state.profile)
        val seats = if (gbMode == com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COOPERATIVE) {
            rawSeats.mapIndexed { idx, s ->
                if (s.kind == PlayerKind.AI) {
                    s.copy(seatIndex = idx, kind = PlayerKind.HUMAN, aiTier = null)
                } else {
                    s.copy(seatIndex = idx)
                }
            }
        } else {
            rawSeats.mapIndexed { idx, s -> s.copy(seatIndex = idx) }
        }
        if (mode != ConnectionMode.PASS_AND_PLAY && seats.count { it.kind == PlayerKind.HUMAN } < 2) {
            val isSameRoom = mode == ConnectionMode.LAN_WIFI ||
                mode == ConnectionMode.LOCAL_WEB_HOST ||
                mode == ConnectionMode.NEARBY_OFFLINE ||
                mode == ConnectionMode.USB_DIRECT ||
                mode == ConnectionMode.UHF_RADIO
            postStatus(
                res().getString(
                    if (isSameRoom) R.string.lobby_same_room_min_humans_warning
                    else R.string.lobby_remote_min_humans_warning
                )
            )
            return
        }
        val creatorSeat = seats.firstOrNull {
            it.kind == PlayerKind.HUMAN && matchesLocalPlayerId(it.playerId, state.profile.publicKeyHex)
        }?.seatIndex ?: seats.firstOrNull { it.kind == PlayerKind.HUMAN }?.seatIndex ?: 0

        _uiState.value = state.copy(
            growingBoardBusy = true,
            growingBoardDrafts = emptyList(),
            growingBoardBlankExchanges = emptyList(),
            growingBoardPreview = null,
            growingBoardActiveFirebaseRoom = null
        )
        viewModelScope.launch(Dispatchers.Default) {
            val latest = _uiState.value
            val outcome = growingBoardCoordinator.startMultiplayerSession(
                mode = gbMode,
                baseRuleset = latest.activeRuleset,
                seats = seats,
                showAllRacks = (gbMode == com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COOPERATIVE),
                hardModeDecay = false
            )
            synchronized(gbStateLock) {
                _uiState.value = _uiState.value.copy(
                    growingBoardSession = outcome.session,
                    growingBoardConnectionMode = mode,
                    growingBoardLocalSeatIndex = if (mode == ConnectionMode.PASS_AND_PLAY) null else creatorSeat,
                    growingBoardActiveFirebaseRoom = null,
                    growingBoardDrafts = emptyList(),
                    growingBoardBlankExchanges = emptyList(),
                    growingBoardPreview = null,
                    growingBoardBusy = false
                )
            }
            if (mode == ConnectionMode.LOCAL_WEB_HOST) {
                bumpWebStateVersion()
            }
            if (mode == ConnectionMode.LAN_WIFI ||
                mode == ConnectionMode.NEARBY_OFFLINE ||
                mode == ConnectionMode.USB_DIRECT ||
                mode == ConnectionMode.INTERNET_WEBRTC
            ) {
                broadcastLiveGrowingBoardSync()
            }
        }
    }

    /** Starts the finished Growing Board game again with the players who are still here. */
    fun rematchLobbyGrowingBoard() {
        val state = _uiState.value
        val finished = state.growingBoardSession?.takeIf { it.isFinished } ?: return
        val mode = state.growingBoardConnectionMode
        if (mode.isLiveLink && state.liveLobbyPeers.isEmpty()) {
            postStatus(res().getString(R.string.lobby_live_connect_everyone))
            return
        }
        _uiState.value = state.copy(connectionMode = mode)
        seatLiveLobby(finished.seats)
        openLobbyForGrowingBoard(finished.mode)
        startLobbyGrowingBoardMatch()
    }

    /** Clears a finished Hard Mode game but keeps its same-room players connected for another. */
    fun returnToGrowingHardSameRoomLobby() {
        if (!_uiState.value.growingHardSameRoom.isActive) return
        synchronized(gbStateLock) {
            if (_uiState.value.growingBoardSession?.isFinished == false) return
            _uiState.value = _uiState.value.copy(
                growingBoardSession = null,
                growingBoardLocalSeatIndex = null,
                growingBoardDrafts = emptyList(),
                growingBoardBlankExchanges = emptyList(),
                growingBoardPreview = null,
                growingBoardBusy = false
            )
        }
    }

    private var lastMissingPackWarningSessionId: String? = null

    /** Display names of the word lists [session] needs that this device doesn't have. */
    fun growingBoardMissingPackNames(
        session: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession
    ): List<String> = growingBoardCoordinator.missingLexiconPacks(session.ruleset).map { it.displayName.ifBlank { it.id } }

    /**
     * Tells the user when a Growing Board game names a word list this device doesn't have. Play
     * stays blocked (see [GrowingBoardCoordinator.missingLexiconPacks]) until it's installed.
     */
    private fun warnIfGrowingBoardPacksMissing(
        session: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession?
    ) {
        if (session == null) return
        val missing = growingBoardCoordinator.missingLexiconPacks(session.ruleset)
        if (missing.isEmpty() || lastMissingPackWarningSessionId == session.sessionId) return
        lastMissingPackWarningSessionId = session.sessionId
        postStatus(res().getString(R.string.growing_board_missing_lexicon, missing.joinToString { it.displayName.ifBlank { it.id } }))
    }

    /**
     * Saves the open local Growing Board game before another one replaces it. Returns false when that save
     * failed: the open game is kept, the save warning is shown, and the caller must not switch away.
     */
    private fun keepGrowingBoardSessionIfUnsaved(): Boolean {
        if (isGrowingBoardNetworkSession()) return true
        val current = _uiState.value.growingBoardSession?.takeIf { !it.isFinished } ?: return true
        val result = growingBoardCoordinator.persistSession(current)
        if (result.saved) {
            _uiState.value = _uiState.value.copy(savedGrowingBoardSlots = result.savedSlots, growingBoardSaveFailed = false)
            return true
        }
        _uiState.value = _uiState.value.copy(savedGrowingBoardSlots = result.savedSlots, growingBoardSaveFailed = true)
        postStatus(res().getString(R.string.growing_board_switch_save_failed))
        return false
    }

    fun resumeGrowingBoardSlot(slotKey: String) {
        if (_uiState.value.growingBoardBusy) return
        // Saves the open game first: an unsaved game stays open rather than being replaced.
        if (!keepGrowingBoardSessionIfUnsaved()) return
        viewModelScope.launch(Dispatchers.Default) {
            val loaded = growingBoardCoordinator.resumeSavedSlot(slotKey)
            warnIfGrowingBoardPacksMissing(loaded)
            val slots = growingBoardCoordinator.listSavedSlots()
            _uiState.value = _uiState.value.copy(
                growingBoardSession = loaded,
                growingBoardConnectionMode = ConnectionMode.PASS_AND_PLAY,
                growingBoardLocalSeatIndex = null,
                growingBoardActiveFirebaseRoom = null,
                growingBoardDrafts = emptyList(),
                growingBoardBlankExchanges = emptyList(),
                growingBoardPreview = null,
                growingBoardBusy = false,
                savedGrowingBoardSlots = slots
            )
        }
    }

    fun deleteGrowingBoardSlot(slotKey: String) {
        viewModelScope.launch(Dispatchers.Default) {
            val slots = growingBoardCoordinator.deleteSavedSlot(slotKey)
            _uiState.value = _uiState.value.copy(savedGrowingBoardSlots = slots)
        }
    }

    fun clearGrowingBoardSession() {
        val state = _uiState.value
        val current = state.growingBoardSession
        val updatedSlots = if (current != null && !current.isFinished && !isGrowingBoardNetworkSession(state)) {
            val result = growingBoardCoordinator.persistSession(current)
            if (!result.saved) {
                // Leaving would drop the only copy of this game's latest moves, so stay on it.
                _uiState.value = _uiState.value.copy(savedGrowingBoardSlots = result.savedSlots, growingBoardSaveFailed = true)
                postStatus(res().getString(R.string.growing_board_switch_save_failed))
                return
            }
            result.savedSlots
        } else {
            growingBoardCoordinator.listSavedSlots()
        }
        if (state.growingHardOnlineRoom != null) {
            leaveOnlineGrowingHardRoom()
            return
        }
        if (state.growingHardSameRoom.isActive) {
            leaveGrowingHardSameRoom()
            return
        }
        _uiState.value = _uiState.value.copy(
            growingBoardSession = null,
            growingBoardConnectionMode = ConnectionMode.PASS_AND_PLAY,
            growingBoardLocalSeatIndex = null,
            growingBoardActiveFirebaseRoom = null,
            growingBoardDrafts = emptyList(),
            growingBoardBlankExchanges = emptyList(),
            growingBoardPreview = null,
            growingBoardBusy = false,
            savedGrowingBoardSlots = updatedSlots
        )
    }

    fun toggleGrowingBoardShowAllRacks() {
        val state = _uiState.value
        val session = state.growingBoardSession ?: return
        val toggled = com.competitivewords.core.engine.GrowingBoardEngine.toggleShowAllRacks(session)
        val saveFailed = if (!isGrowingBoardNetworkSession(state)) {
            !growingBoardCoordinator.persistSession(toggled).saved
        } else {
            state.growingBoardSaveFailed
        }
        _uiState.value = state.copy(growingBoardSession = toggled, growingBoardSaveFailed = saveFailed)
        propagateGrowingBoardUpdate(toggled)
    }

    /** Executes a draft "Steal the Blank" exchange in Growing Board mode when the active player holds the matching letter. */
    fun stealGrowingBoardBlankAt(coord: Coord): Boolean {
        val state = _uiState.value
        val session = state.growingBoardSession ?: return false
        if (session.isFinished || state.growingBoardBusy || !session.ruleset.allowStealBlank) return false
        if (!isLocalGrowingBoardPlayersTurn(session, state)) return false
        val seat = session.activeSeatIndex
        val activeSeat = session.seats.getOrNull(seat) ?: return false
        if (activeSeat.kind != PlayerKind.HUMAN) return false
        val currentExchanges = state.growingBoardBlankExchanges
        if (currentExchanges.any { it.boardCoord == coord }) return false
        val maskedBoard = com.competitivewords.core.engine.GrowingBoardEngine.boardMaskedForSeat(session, seat)
        val baseRack = session.activeRack()
        val (effectiveBoard, effectiveRack) = MatchEngine.applyBlankExchanges(maskedBoard, baseRack, currentExchanges)
            ?: return false
        val placed = effectiveBoard.tileAt(coord) ?: return false
        val needed = placed.tile.assignedBlankSymbol?.takeIf { placed.tile.isBlank && it.isNotEmpty() } ?: return false
        val draftedTileIds = state.growingBoardDrafts.map { it.tile.id }.toSet()
        val matchingTile = effectiveRack.firstOrNull {
            !it.isBlank && it.id !in draftedTileIds && it.symbol.equals(needed, ignoreCase = true)
        } ?: return false
        val nextExchanges = currentExchanges + BlankExchange(coord, matchingTile.id)
        val drafts = state.growingBoardDrafts
        val preview = growingBoardCoordinator.evaluatePreview(session, drafts, nextExchanges, seatIndex = seat)
        _uiState.value = state.copy(
            growingBoardBlankExchanges = nextExchanges,
            growingBoardPreview = preview
        )
        if (sfxEnabled()) GameSoundEffects.playTileTap()
        return true
    }

    fun placeGrowingBoardDraft(coord: Coord, tile: Tile, assignedBlankSymbol: String?) {
        val state = _uiState.value
        val session = state.growingBoardSession ?: return
        if (session.isFinished || state.growingBoardBusy) return
        if (!isLocalGrowingBoardPlayersTurn(session, state)) return
        val seat = resolveGrowingBoardViewingSeat(session, state)
        val (nextDrafts, preview) = growingBoardCoordinator.placeDraft(
            session = session,
            currentDrafts = state.growingBoardDrafts,
            currentBlankExchanges = state.growingBoardBlankExchanges,
            coord = coord,
            tile = tile,
            blankSymbol = assignedBlankSymbol,
            seatIndex = seat
        )
        _uiState.value = state.copy(
            growingBoardDrafts = nextDrafts,
            growingBoardPreview = preview
        )
    }

    fun removeGrowingBoardDraftAt(coord: Coord) {
        val state = _uiState.value
        val session = state.growingBoardSession ?: return
        if (session.isFinished || state.growingBoardBusy) return
        val seat = resolveGrowingBoardViewingSeat(session, state)
        val (nextDrafts, preview) = growingBoardCoordinator.removeDraftAt(
            session = session,
            currentDrafts = state.growingBoardDrafts,
            currentBlankExchanges = state.growingBoardBlankExchanges,
            coord = coord,
            seatIndex = seat
        )
        _uiState.value = state.copy(
            growingBoardDrafts = nextDrafts,
            growingBoardPreview = preview
        )
    }

    /** Undoes only the last placed draft tile and returns its coordinate so the cursor resets cleanly. */
    fun undoLastGrowingBoardDraft(): Coord? {
        val state = _uiState.value
        val session = state.growingBoardSession ?: return null
        if (session.isFinished || state.growingBoardBusy) return null
        val seat = resolveGrowingBoardViewingSeat(session, state)
        val (nextDrafts, preview, removedCoord) = growingBoardCoordinator.undoLastDraft(
            session = session,
            currentDrafts = state.growingBoardDrafts,
            currentBlankExchanges = state.growingBoardBlankExchanges,
            seatIndex = seat
        )
        _uiState.value = state.copy(
            growingBoardDrafts = nextDrafts,
            growingBoardPreview = preview
        )
        return removedCoord
    }

    fun recallGrowingBoardDrafts() {
        _uiState.value = _uiState.value.copy(
            growingBoardDrafts = emptyList(),
            growingBoardBlankExchanges = emptyList(),
            growingBoardPreview = null
        )
    }

    /** Advances Hard Mode Decaying Board timer by 1 second during an active turn (local or authoritative host). */
    fun tickGrowingBoardDecay() {
        val state = _uiState.value
        val session = state.growingBoardSession ?: return
        if (!session.hardModeDecay || session.isFinished || state.growingBoardBusy) return
        if (!shouldLocalDeviceDriveGrowingBoardDecay(session, state)) return
        // Each second is counted once. A tick that arrives while an earlier one is still computing (its
        // legal-move search can take a while) adds its second to the pending count, and the running worker
        // applies it to the newest session.
        synchronized(growingBoardDecayQueueLock) {
            // Seconds belong to the turn they were counted in; a new turn or game starts from zero.
            val key = decayTurnKey(session)
            if (key != growingBoardPendingDecayTurnKey) {
                growingBoardPendingDecaySeconds = 0
                growingBoardPendingDecayTurnKey = key
            }
            growingBoardPendingDecaySeconds++
        }
        if (!growingBoardDecayWorkerRunning.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.Default) {
            try {
                drainGrowingBoardDecaySeconds()
            } finally {
                growingBoardDecayWorkerRunning.set(false)
            }
        }
    }

    private val growingBoardDecayQueueLock = Any()
    /** Elapsed seconds not applied yet, all from the turn named by [growingBoardPendingDecayTurnKey]. */
    private var growingBoardPendingDecaySeconds = 0
    private var growingBoardPendingDecayTurnKey: String? = null

    private fun decayTurnKey(session: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession): String =
        "${session.sessionId}#${session.turnNumber}#${session.activeSeatIndex}"

    /** The pending seconds for [session]'s turn; seconds counted in another turn or game are dropped. */
    private fun pendingDecaySecondsFor(session: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession): Int = synchronized(growingBoardDecayQueueLock) {
        val key = decayTurnKey(session)
        if (key != growingBoardPendingDecayTurnKey) {
            growingBoardPendingDecaySeconds = 0
            growingBoardPendingDecayTurnKey = key
        }
        growingBoardPendingDecaySeconds
    }

    private val growingBoardDecayWorkerRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun drainGrowingBoardDecaySeconds() {
        while (true) {
            val state = _uiState.value
            val session = state.growingBoardSession
            if (session == null || !session.hardModeDecay || session.isFinished ||
                !shouldLocalDeviceDriveGrowingBoardDecay(session, state)
            ) {
                synchronized(growingBoardDecayQueueLock) { growingBoardPendingDecaySeconds = 0 }
                return
            }
            val seconds = pendingDecaySecondsFor(session)
            if (seconds <= 0) return
            val prevRingsLost = session.decayRingsLost
            val tick = growingBoardCoordinator.tickDecaySecond(
                session = session,
                currentDrafts = state.growingBoardDrafts,
                currentBlankExchanges = state.growingBoardBlankExchanges,
                persistLocally = !isGrowingBoardNetworkSession(state),
                elapsedSeconds = seconds
            )
            if (tick == null) {
                synchronized(growingBoardDecayQueueLock) { growingBoardPendingDecaySeconds = 0 }
                return
            }
            val draftUpdate = tick.drafts
            var committedOutcome: GrowingBoardCoordinator.StepOutcome? = null
            val committed = synchronized(gbStateLock) {
                val current = _uiState.value
                // A play, swap or other update landed while this was computing: its session is newer, so
                // retry on it. The same seconds apply only if it is still the same turn (a draft change);
                // a new turn drops them, so one seat's elapsed time never runs another seat's clock.
                if (current.growingBoardSession !== session ||
                    current.growingBoardDrafts !== state.growingBoardDrafts ||
                    current.growingBoardBlankExchanges !== state.growingBoardBlankExchanges
                ) {
                    return@synchronized false
                }
                // Saved only now that this session is confirmed current.
                val outcome = growingBoardCoordinator.persistComputedSession(tick.session, persistLocally = tick.save)
                committedOutcome = outcome
                synchronized(growingBoardDecayQueueLock) {
                    if (growingBoardPendingDecayTurnKey == decayTurnKey(session)) {
                        growingBoardPendingDecaySeconds = (growingBoardPendingDecaySeconds - seconds).coerceAtLeast(0)
                    }
                }
                _uiState.value = current.copy(
                    growingBoardSession = outcome.session,
                    growingBoardDrafts = draftUpdate.drafts,
                    growingBoardBlankExchanges = draftUpdate.blankExchanges,
                    growingBoardPreview = draftUpdate.preview,
                    matchHistory = outcome.savedHistory ?: current.matchHistory,
                    // Most ticks skip the save; those keep the last save's warning instead of clearing it.
                    growingBoardSaveFailed = if (outcome.saveAttempted || outcome.finishedEntry != null) {
                        outcome.saveFailed
                    } else {
                        current.growingBoardSaveFailed
                    },
                    savedGrowingBoardSlots = outcome.savedSlots,
                    growingBoardStats = outcome.stats ?: current.growingBoardStats
                )
                true
            }
            val outcome = committedOutcome
            if (!committed || outcome == null) continue
            val next = outcome.session
            val ringCollapsed = next.decayRingsLost > prevRingsLost || next.isFinished
            val activeSec = next.decaySecondsForSeat(next.activeSeatIndex)
            if (state.growingHardSameRoom.isActive && state.growingHardSameRoom.isHost) {
                growingHardSameRoomCoordinator.broadcastSession(next)
            } else if (state.growingHardOnlineRoom != null && (ringCollapsed || seconds > 1 || activeSec % 3 == 0)) {
                publishOnlineGrowingHardSnapshot(state.growingHardOnlineRoom, next)
            }
        }
    }

    fun submitGrowingBoardPlay() {
        val state = _uiState.value
        val session = state.growingBoardSession ?: return
        val drafts = state.growingBoardDrafts
        val exchanges = state.growingBoardBlankExchanges
        if (session.isFinished || drafts.isEmpty() || state.growingBoardBusy) return
        if (!isLocalGrowingBoardPlayersTurn(session, state)) return

        // Hard Mode Same-Room Guest: send action to authoritative host
        if (isLocalGrowingHardSameRoomGuest(state)) {
            val reqId = UUID.randomUUID().toString().take(12)
            gbHardGuestPendingRequestId = reqId
            _uiState.value = state.copy(growingBoardBusy = true)
            val sent = growingHardSameRoomCoordinator.sendGuestActionRequest(
                com.competitivewords.core.protocol.PeerMessage.FfaActionRequest(
                    sessionId = session.sessionId,
                    requestId = reqId,
                    expectedBoardWidth = session.sharedSlot().board.width,
                    actionKind = "PLAY",
                    placements = drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) },
                    blankExchanges = exchanges
                )
            )
            if (!sent) {
                gbHardGuestPendingRequestId = null
                _uiState.value = _uiState.value.copy(growingBoardBusy = false)
            } else {
                startGrowingHardGuestTimeout(reqId)
            }
            return
        }

        val seat = resolveGrowingBoardViewingSeat(session, state)
        val persistLocal = !isGrowingBoardNetworkSession(state)
        _uiState.value = state.copy(growingBoardBusy = true)
        viewModelScope.launch(Dispatchers.Default) {
            val outcome = growingBoardCoordinator.submitHumanPlay(
                session = session,
                drafts = drafts,
                blankExchanges = exchanges,
                seatIndex = seat,
                persistLocally = persistLocal
            )
            if (outcome == null) {
                _uiState.value = _uiState.value.copy(growingBoardBusy = false)
                return@launch
            }
            if (sfxEnabled()) {
                GameSoundEffects.playWordScored(outcome.session.lastExpansionEvent != null)
            }
            synchronized(gbStateLock) {
                _uiState.value = _uiState.value.copy(
                    growingBoardSession = outcome.session,
                    growingBoardDrafts = emptyList(),
                    growingBoardBlankExchanges = emptyList(),
                    growingBoardPreview = null,
                    growingBoardBusy = false,
                    matchHistory = outcome.savedHistory ?: _uiState.value.matchHistory,
                    growingBoardSaveFailed = outcome.saveFailed,
                    savedGrowingBoardSlots = outcome.savedSlots,
                    growingBoardStats = outcome.stats ?: _uiState.value.growingBoardStats
                )
            }
            propagateGrowingBoardUpdate(outcome.session)
        }
    }

    fun submitGrowingBoardSwap(tileIds: List<Int>) {
        val state = _uiState.value
        val session = state.growingBoardSession ?: return
        if (session.isFinished || tileIds.isEmpty() || state.growingBoardBusy) return
        if (!isLocalGrowingBoardPlayersTurn(session, state)) return

        // Hard Mode Same-Room Guest: send swap request to authoritative host
        if (isLocalGrowingHardSameRoomGuest(state)) {
            val reqId = UUID.randomUUID().toString().take(12)
            gbHardGuestPendingRequestId = reqId
            _uiState.value = state.copy(growingBoardBusy = true)
            val sent = growingHardSameRoomCoordinator.sendGuestActionRequest(
                com.competitivewords.core.protocol.PeerMessage.FfaActionRequest(
                    sessionId = session.sessionId,
                    requestId = reqId,
                    expectedBoardWidth = session.sharedSlot().board.width,
                    actionKind = "SWAP",
                    swapTileIds = tileIds
                )
            )
            if (!sent) {
                gbHardGuestPendingRequestId = null
                _uiState.value = _uiState.value.copy(growingBoardBusy = false)
            } else {
                startGrowingHardGuestTimeout(reqId)
            }
            return
        }

        val seat = resolveGrowingBoardViewingSeat(session, state)
        val persistLocal = !isGrowingBoardNetworkSession(state)
        _uiState.value = state.copy(growingBoardBusy = true)
        viewModelScope.launch(Dispatchers.Default) {
            val outcome = growingBoardCoordinator.submitHumanSwap(
                session = session,
                tileIds = tileIds,
                seatIndex = seat,
                persistLocally = persistLocal
            )
            if (outcome == null) {
                _uiState.value = _uiState.value.copy(growingBoardBusy = false)
                return@launch
            }
            synchronized(gbStateLock) {
                _uiState.value = _uiState.value.copy(
                    growingBoardSession = outcome.session,
                    growingBoardDrafts = emptyList(),
                    growingBoardBlankExchanges = emptyList(),
                    growingBoardPreview = null,
                    growingBoardBusy = false,
                    matchHistory = outcome.savedHistory ?: _uiState.value.matchHistory,
                    growingBoardSaveFailed = outcome.saveFailed,
                    savedGrowingBoardSlots = outcome.savedSlots,
                    growingBoardStats = outcome.stats ?: _uiState.value.growingBoardStats
                )
            }
            propagateGrowingBoardUpdate(outcome.session)
        }
    }

    /**
     * Called while a human seat is on turn with no swap available. That seat was kept on turn only because
     * its word search could not finish; a longer search either confirms a play (nothing changes) or proves
     * there is none, and then the turn moves on so the game can't stall. Only the device that owns the
     * session state runs it.
     */
    fun recheckGrowingBoardStuckSeat() {
        val state = _uiState.value
        val session = state.growingBoardSession ?: return
        if (session.isFinished || state.growingBoardBusy || growingBoardStuckRecheckRunning) return
        val seat = session.seats.getOrNull(session.activeSeatIndex) ?: return
        if (seat.kind != PlayerKind.HUMAN || state.growingBoardDrafts.isNotEmpty()) return
        if (isLocalGrowingHardSameRoomGuest(state)) return
        val onlineRoom = state.growingHardOnlineRoom
        if (onlineRoom != null && onlineRoom.hostUid != authenticatedUid) return
        val cloudRoom = state.growingBoardActiveFirebaseRoom
        if (cloudRoom != null && cloudRoom.hostUid != authenticatedUid) return
        val persistLocal = !isGrowingBoardNetworkSession(state)
        growingBoardStuckRecheckRunning = true
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val next = growingBoardCoordinator.recheckStuckSeat(session) ?: return@launch
                var outcome: GrowingBoardCoordinator.StepOutcome? = null
                val applied = synchronized(gbStateLock) {
                    // A play, swap, decay tick or another game that landed during the search wins over
                    // this result, so check before saving: the save must not replace a newer game's.
                    if (_uiState.value.growingBoardSession !== session) return@synchronized false
                    val saved = growingBoardCoordinator.persistComputedSession(next, persistLocally = persistLocal)
                    outcome = saved
                    _uiState.value = _uiState.value.copy(
                        growingBoardSession = saved.session,
                        growingBoardDrafts = emptyList(),
                        growingBoardBlankExchanges = emptyList(),
                        growingBoardPreview = null,
                        matchHistory = saved.savedHistory ?: _uiState.value.matchHistory,
                        growingBoardSaveFailed = if (saved.saveAttempted || saved.finishedEntry != null) {
                            saved.saveFailed
                        } else {
                            _uiState.value.growingBoardSaveFailed
                        },
                        savedGrowingBoardSlots = saved.savedSlots,
                        growingBoardStats = saved.stats ?: _uiState.value.growingBoardStats
                    )
                    true
                }
                val result = outcome
                if (applied && result != null) propagateGrowingBoardUpdate(result.session)
            } finally {
                growingBoardStuckRecheckRunning = false
            }
        }
    }

    @Volatile
    private var growingBoardStuckRecheckRunning = false

    fun stepGrowingBoardAiTurn() {
        val state = _uiState.value
        val session = state.growingBoardSession ?: return
        if (session.isFinished || state.growingBoardBusy) return
        val seat = session.seats.getOrNull(session.activeSeatIndex) ?: return
        if (seat.kind != PlayerKind.AI) return
        _uiState.value = state.copy(growingBoardBusy = true)
        viewModelScope.launch(Dispatchers.Default) {
            val next = growingBoardCoordinator.computeAiTurn(session)
            val outcome = synchronized(gbStateLock) {
                val current = _uiState.value.growingBoardSession
                if (current !== session || next == null) {
                    // The player left or changed the game during the search. Saving this move would bring
                    // the old game back, so drop it; the screen asks again if it is still a computer's turn.
                    if (current?.sessionId == session.sessionId) {
                        _uiState.value = _uiState.value.copy(growingBoardBusy = false)
                    }
                    return@launch
                }
                val outcome = growingBoardCoordinator.persistComputedSession(next)
                _uiState.value = _uiState.value.copy(
                    growingBoardSession = outcome.session,
                    growingBoardDrafts = emptyList(),
                    growingBoardBlankExchanges = emptyList(),
                    growingBoardPreview = null,
                    growingBoardBusy = false,
                    matchHistory = outcome.savedHistory ?: _uiState.value.matchHistory,
                    growingBoardSaveFailed = outcome.saveFailed,
                    savedGrowingBoardSlots = outcome.savedSlots,
                    growingBoardStats = outcome.stats ?: _uiState.value.growingBoardStats
                )
                outcome
            }
            propagateGrowingBoardUpdate(outcome.session)
        }
    }

    private fun propagateGrowingBoardUpdate(
        session: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession
    ) {
        val stateAfter = _uiState.value
        val hardOnline = stateAfter.growingHardOnlineRoom
        if (hardOnline != null) {
            publishOnlineGrowingHardSnapshot(hardOnline, session)
            return
        }
        if (stateAfter.growingHardSameRoom.isActive && stateAfter.growingHardSameRoom.isHost) {
            growingHardSameRoomCoordinator.broadcastSession(session)
            return
        }
        val cloudRoom = stateAfter.growingBoardActiveFirebaseRoom
        if (cloudRoom != null && stateAfter.growingBoardConnectionMode == ConnectionMode.FIREBASE_CLOUD) {
            firebaseCoordinator.publishGrowingBoardCloudState(cloudRoom, session)
        }
        if (stateAfter.growingBoardConnectionMode == ConnectionMode.LOCAL_WEB_HOST) {
            bumpWebStateVersion()
        }
        if (stateAfter.growingBoardConnectionMode == ConnectionMode.LAN_WIFI ||
            stateAfter.growingBoardConnectionMode == ConnectionMode.NEARBY_OFFLINE ||
            stateAfter.growingBoardConnectionMode == ConnectionMode.USB_DIRECT ||
            stateAfter.growingBoardConnectionMode == ConnectionMode.INTERNET_WEBRTC
        ) {
            broadcastLiveGrowingBoardSync()
        }
    }

    // ---- Non-Hard Growing Board Cloud / Web / P2P / SMS / UHF / QR / NFC Sync ----

    private fun resolveCloudGrowingBoardLocalSeat(
        room: MultiplayerRoomDoc,
        session: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession
    ): Int {
        val localPeerId = _uiState.value.profile.publicKeyHex
        session.seats.firstOrNull { matchesLocalPlayerId(it.playerId, localPeerId) }?.let { return it.seatIndex }
        if (authenticatedUid.isNotBlank()) {
            session.seats.firstOrNull { it.playerId == authenticatedUid }?.let { return it.seatIndex }
            val memberIdx = room.members.indexOfFirst { it.uid == authenticatedUid }
            if (memberIdx in session.seats.indices) {
                val memberPeerId = room.members[memberIdx].peerId
                session.seats.firstOrNull { it.playerId == memberPeerId }?.let { return it.seatIndex }
                return session.seats[memberIdx].seatIndex
            }
        }
        return session.seats.firstOrNull { it.kind == PlayerKind.HUMAN }?.seatIndex ?: 0
    }

    private fun applyAsyncCloudGrowingBoardRoomAndSnapshot(
        room: MultiplayerRoomDoc,
        rawSession: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession
    ) {
        p2pSession = null
        val localSeat = resolveCloudGrowingBoardLocalSeat(room, rawSession)
        val seatsNow = room.members.mapIndexed { idx, member ->
            PlayerSeat(idx, member.peerId, member.displayName, PlayerKind.HUMAN)
        }
        synchronized(gbStateLock) {
            _uiState.value = _uiState.value.copy(
                connectionMode = ConnectionMode.FIREBASE_CLOUD,
                lobbyGameVariant = LobbyGameVariant.GROWING_BOARD,
                lobbyGrowingBoardMode = rawSession.mode,
                lobbyItemModeEnabled = false,
                activeFirebaseRoom = room,
                growingBoardActiveFirebaseRoom = room,
                roomCode = room.roomCode,
                lobbySeats = seatsNow.ifEmpty { rawSession.seats },
                growingBoardSession = rawSession,
                growingBoardConnectionMode = ConnectionMode.FIREBASE_CLOUD,
                growingBoardLocalSeatIndex = localSeat,
                growingBoardDrafts = emptyList(),
                growingBoardBlankExchanges = emptyList(),
                growingBoardPreview = null,
                growingBoardBusy = false
            )
        }
        recordRemotelyFinishedGrowingBoard(rawSession)
    }

    private fun broadcastLiveGrowingBoardSync() {
        val session = _uiState.value.growingBoardSession ?: return
        val code = runCatching { GrowingBoardSessionCodec.encodeCompactTurnCode(session) }.getOrNull() ?: return
        val packet = com.competitivewords.core.protocol.PeerMessage.TurnStateSync(
            matchId = session.sessionId,
            turnNumber = GrowingBoardSessionCodec.syncRevision(session),
            encodedTurnCode = code
        )
        val relay = liveTurnRelayTransport ?: reliableWrapper
        relay?.broadcast(packet)
    }

    fun exportActiveGrowingBoardMessageTurn(): Pair<String, String>? {
        val session = _uiState.value.growingBoardSession ?: return null
        val code = runCatching { GrowingBoardSessionCodec.encodeCompactTurnCode(session) }.getOrNull() ?: return null
        val msg = GrowingBoardSessionCodec.formatShareMessage(session, code)
        return code to msg
    }

    fun exportActiveGrowingBoardUhfBytes(): ByteArray? {
        val session = _uiState.value.growingBoardSession ?: return null
        return runCatching { GrowingBoardSessionCodec.encodeCompactBytes(session) }.getOrNull()
    }

    fun importGrowingBoardTurnCode(
        rawCodeOrLink: String,
        targetMode: ConnectionMode = ConnectionMode.SMS_MMS_RCS
    ): Boolean {
        val decoded = GrowingBoardSessionCodec.decodeCompactTurnCode(
            rawCodeOrLink,
            _uiState.value.installedLexicons
        ) ?: return false
        return applyDecodedGrowingBoardSession(decoded, targetMode)
    }

    fun importGrowingBoardUhfBytes(bytes: ByteArray): Boolean {
        val decoded = GrowingBoardSessionCodec.decodeCompactBytes(
            bytes,
            _uiState.value.installedLexicons
        ) ?: return false
        return applyDecodedGrowingBoardSession(decoded, ConnectionMode.UHF_RADIO)
    }

    private fun applyIncomingGrowingBoardTurnCode(rawCode: String, targetMode: ConnectionMode): Boolean {
        val decoded = GrowingBoardSessionCodec.decodeCompactTurnCode(
            rawCode,
            _uiState.value.installedLexicons
        ) ?: return false
        return applyDecodedGrowingBoardSession(decoded, targetMode)
    }

    private fun applyDecodedGrowingBoardSession(
        decoded: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession,
        targetMode: ConnectionMode
    ): Boolean {
        val cur = _uiState.value.growingBoardSession
        if (cur != null && !GrowingBoardSessionCodec.isNewerThan(decoded, cur)) {
            return false
        }
        val localPeerId = _uiState.value.profile.publicKeyHex
        val existingBoundSeat = if (cur?.sessionId == decoded.sessionId) _uiState.value.growingBoardLocalSeatIndex else null
        val resolvedSeat = existingBoundSeat
            ?: decoded.seats.firstOrNull {
                it.kind == PlayerKind.HUMAN && matchesLocalPlayerId(it.playerId, localPeerId)
            }?.seatIndex
            ?: decoded.activeSeatIndex.takeIf { decoded.activeSeat().kind == PlayerKind.HUMAN }
            ?: decoded.seats.firstOrNull { it.kind == PlayerKind.HUMAN }?.seatIndex
            ?: 0

        synchronized(gbStateLock) {
            _uiState.value = _uiState.value.copy(
                connectionMode = targetMode,
                lobbyGameVariant = LobbyGameVariant.GROWING_BOARD,
                lobbyGrowingBoardMode = decoded.mode,
                lobbyItemModeEnabled = false,
                lobbySeats = decoded.seats,
                growingBoardSession = decoded,
                growingBoardConnectionMode = targetMode,
                growingBoardLocalSeatIndex = resolvedSeat,
                growingBoardDrafts = emptyList(),
                growingBoardBlankExchanges = emptyList(),
                growingBoardPreview = null,
                growingBoardBusy = false,
                statusMessage = res().getString(
                    if (targetMode == ConnectionMode.UHF_RADIO) R.string.uhf_turn_received_status
                    else R.string.sms_turn_loaded_status,
                    decoded.activeSeat().displayName
                )
            )
        }
        // After the loaded-turn status, so the missing-pack warning is the one left showing.
        warnIfGrowingBoardPacksMissing(decoded)
        if (isLocalGrowingBoardPlayersTurn(decoded, _uiState.value) && sfxEnabled()) {
            GameSoundEffects.playTurnReady()
        }
        bumpWebStateVersion()
        recordRemotelyFinishedGrowingBoard(decoded)
        return true
    }

    private fun applyBrowserGrowingBoardPlayInternal(
        session: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession,
        seat: Int,
        placements: List<TilePlacementInput>,
        blankExchanges: List<BlankExchange> = emptyList()
    ): WebActionResult {
        val baseRack = session.racks[seat].orEmpty()
        val effRack = if (blankExchanges.isNotEmpty()) {
            MatchEngine.applyBlankExchanges(session.sharedSlot().board, baseRack, blankExchanges)?.second ?: baseRack
        } else {
            baseRack
        }
        val drafts = placements.mapNotNull { p ->
            val tile = effRack.firstOrNull { it.id == p.tileId } ?: return@mapNotNull null
            DraftPlacement(p.coord, tile, p.assignedBlankSymbol)
        }
        val preview = growingBoardCoordinator.evaluatePreview(session, drafts, blankExchanges, seatIndex = seat)
        if (preview !is MatchEngine.MovePreviewResult.Valid) {
            val invalid = preview as? MatchEngine.MovePreviewResult.Invalid
            return WebActionResult(
                ok = false,
                error = if (invalid != null) AppLocalization.invalidMoveMessage(res(), invalid) else res().getString(R.string.match_preview_loop),
                invalidCode = invalid?.code,
                invalidWords = invalid?.invalidWords.orEmpty()
            )
        }
        val outcome = growingBoardCoordinator.submitHumanPlay(
            session = session,
            drafts = drafts,
            blankExchanges = blankExchanges,
            seatIndex = seat,
            persistLocally = false
        ) ?: return WebActionResult(false, error = "Could not apply move")
        if (sfxEnabled()) GameSoundEffects.playWordScored(outcome.session.lastExpansionEvent != null)
        synchronized(gbStateLock) {
            _uiState.value = _uiState.value.copy(
                growingBoardSession = outcome.session,
                growingBoardDrafts = emptyList(),
                growingBoardBlankExchanges = emptyList(),
                growingBoardPreview = null,
                growingBoardBusy = false,
                matchHistory = outcome.savedHistory ?: _uiState.value.matchHistory,
                growingBoardStats = outcome.stats ?: _uiState.value.growingBoardStats
            )
        }
        propagateGrowingBoardUpdate(outcome.session)
        val lastRec = outcome.session.sharedSlot().turnHistory.lastOrNull()
        return WebActionResult(
            ok = true,
            scoreDelta = lastRec?.scoreDelta ?: preview.totalScore,
            formedWords = lastRec?.formedWords?.map { it.word }?.ifEmpty { null }
                ?: preview.formedWords.map { it.word }
        )
    }

    private fun applyBrowserGrowingBoardSwapInternal(
        session: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession,
        seat: Int,
        tileIds: List<Int>
    ): WebActionResult {
        if (tileIds.isEmpty()) return WebActionResult(false, error = "Pick at least one tile to swap")
        val outcome = growingBoardCoordinator.submitHumanSwap(
            session = session,
            tileIds = tileIds,
            seatIndex = seat,
            persistLocally = false
        ) ?: return WebActionResult(false, error = "Cannot swap right now")
        synchronized(gbStateLock) {
            _uiState.value = _uiState.value.copy(
                growingBoardSession = outcome.session,
                growingBoardDrafts = emptyList(),
                growingBoardBlankExchanges = emptyList(),
                growingBoardPreview = null,
                growingBoardBusy = false,
                matchHistory = outcome.savedHistory ?: _uiState.value.matchHistory,
                growingBoardStats = outcome.stats ?: _uiState.value.growingBoardStats
            )
        }
        propagateGrowingBoardUpdate(outcome.session)
        return WebActionResult(ok = true)
    }

    // ---- Growing Board Hard Mode: Real-Time Same-Room Multiplayer (LAN, Web Host, Nearby, USB) ----

    fun selectGrowingHardSameRoomTransport(transport: FfaSameRoomTransport) {
        growingHardSameRoomCoordinator.selectTransport(transport)
    }

    fun setGrowingHardWebHostRequirePin(requirePin: Boolean) {
        growingHardSameRoomCoordinator.setWebHostRequirePin(requirePin)
    }

    fun regenerateGrowingHardWebHostPin() {
        growingHardSameRoomCoordinator.regenerateWebHostPin()
    }

    fun startGrowingHardLanHost(
        maxPlayers: Int,
        mode: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode,
        decayStyle: com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle = com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle.OUTER_RING
    ) {
        detachOnlineGrowingHardListeners()
        _uiState.value = _uiState.value.copy(growingHardOnlineRoom = null, growingHardOnlineStatus = null)
        growingHardSameRoomCoordinator.startLanHost(maxPlayers, mode, decayStyle)
    }

    fun startGrowingHardLanDiscovery() {
        detachOnlineGrowingHardListeners()
        _uiState.value = _uiState.value.copy(growingHardOnlineRoom = null, growingHardOnlineStatus = null)
        growingHardSameRoomCoordinator.startLanDiscovery()
    }

    fun connectGrowingHardLanHost(host: String, port: Int) {
        detachOnlineGrowingHardListeners()
        _uiState.value = _uiState.value.copy(growingHardOnlineRoom = null, growingHardOnlineStatus = null)
        growingHardSameRoomCoordinator.connectToLanHost(host, port)
    }

    fun startGrowingHardLocalWebHost(
        maxPlayers: Int,
        mode: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode,
        decayStyle: com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle = com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle.OUTER_RING
    ) {
        detachOnlineGrowingHardListeners()
        _uiState.value = _uiState.value.copy(growingHardOnlineRoom = null, growingHardOnlineStatus = null)
        growingHardSameRoomCoordinator.startLocalWebHost(maxPlayers, mode, decayStyle)
    }

    fun startGrowingHardNearbyHost(
        maxPlayers: Int,
        mode: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode,
        decayStyle: com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle = com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle.OUTER_RING
    ) {
        detachOnlineGrowingHardListeners()
        _uiState.value = _uiState.value.copy(growingHardOnlineRoom = null, growingHardOnlineStatus = null)
        growingHardSameRoomCoordinator.startNearbyHost(maxPlayers, mode, decayStyle)
    }

    fun startGrowingHardNearbyDiscovery() {
        detachOnlineGrowingHardListeners()
        _uiState.value = _uiState.value.copy(growingHardOnlineRoom = null, growingHardOnlineStatus = null)
        growingHardSameRoomCoordinator.startNearbyDiscovery()
    }

    fun joinGrowingHardNearbyEndpoint(endpointId: String) {
        growingHardSameRoomCoordinator.joinNearbyEndpoint(endpointId)
    }

    fun startGrowingHardUsbHost(
        maxPlayers: Int,
        mode: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode,
        decayStyle: com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle = com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle.OUTER_RING
    ) {
        detachOnlineGrowingHardListeners()
        _uiState.value = _uiState.value.copy(growingHardOnlineRoom = null, growingHardOnlineStatus = null)
        growingHardSameRoomCoordinator.startUsbHost(maxPlayers, mode, decayStyle)
    }

    fun connectGrowingHardUsbHost(
        hostIp: String,
        port: Int = com.competitivewords.app.network.UsbDirectTransport.DEFAULT_USB_TCP_PORT
    ) {
        detachOnlineGrowingHardListeners()
        _uiState.value = _uiState.value.copy(growingHardOnlineRoom = null, growingHardOnlineStatus = null)
        growingHardSameRoomCoordinator.connectUsbHost(hostIp, port)
    }

    fun leaveGrowingHardSameRoom() {
        gbHardGuestTimeoutJob?.cancel()
        gbHardGuestTimeoutJob = null
        gbHardGuestPendingRequestId = null
        if (gbHardSameRoomInitialized) {
            growingHardSameRoomCoordinator.stopAll(preserveTransport = true)
        }
        synchronized(gbStateLock) {
            _uiState.value = _uiState.value.copy(
                growingBoardSession = null,
                growingBoardConnectionMode = ConnectionMode.PASS_AND_PLAY,
                growingBoardLocalSeatIndex = null,
                growingBoardDrafts = emptyList(),
                growingBoardBlankExchanges = emptyList(),
                growingBoardPreview = null,
                growingBoardBusy = false,
                growingHardOnlineStatus = null
            )
        }
    }

    fun startGrowingHardSameRoomMatch() {
        val sr = _uiState.value.growingHardSameRoom
        if (!sr.isActive || !sr.isHost || sr.players.size < 2 || _uiState.value.growingBoardBusy) return
        val baseRuleset = _uiState.value.activeRuleset
        val mode = growingHardSameRoomCoordinator.resolvedMode()
        val decayStyle = growingHardSameRoomCoordinator.resolvedDecayStyle()
        val seats = growingHardSameRoomCoordinator.captureRosterAndCloseAdmission().mapIndexed { idx, p ->
            PlayerSeat(idx, p.playerId, p.displayName, PlayerKind.HUMAN)
        }
        val connMode = when (sr.transport) {
            FfaSameRoomTransport.LAN_WIFI -> ConnectionMode.LAN_WIFI
            FfaSameRoomTransport.LOCAL_WEB_HOST -> ConnectionMode.LOCAL_WEB_HOST
            FfaSameRoomTransport.NEARBY_OFFLINE -> ConnectionMode.NEARBY_OFFLINE
            FfaSameRoomTransport.USB_DIRECT -> ConnectionMode.USB_DIRECT
        }
        _uiState.value = _uiState.value.copy(growingBoardBusy = true, growingHardOnlineStatus = null)
        viewModelScope.launch(Dispatchers.Default) {
            val outcome = try {
                growingBoardCoordinator.startMultiplayerSession(
                    mode = mode,
                    baseRuleset = baseRuleset,
                    seats = seats,
                    showAllRacks = (mode == com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COOPERATIVE),
                    hardModeDecay = true,
                    decayStyle = decayStyle
                )
            } catch (e: Exception) {
                growingHardSameRoomCoordinator.reopenAdmission()
                _uiState.value = _uiState.value.copy(growingBoardBusy = false)
                if (e is kotlinx.coroutines.CancellationException) throw e
                postStatus(res().getString(R.string.status_match_start_failed, e.message ?: e.javaClass.simpleName))
                return@launch
            }
            synchronized(gbStateLock) {
                _uiState.value = _uiState.value.copy(
                    growingBoardSession = outcome.session,
                    growingBoardConnectionMode = connMode,
                    growingBoardLocalSeatIndex = 0,
                    growingBoardActiveFirebaseRoom = null,
                    growingBoardDrafts = emptyList(),
                    growingBoardBlankExchanges = emptyList(),
                    growingBoardPreview = null,
                    growingBoardBusy = false
                )
            }
            // The session now decides who may join (only its own seats while it runs).
            growingHardSameRoomCoordinator.reopenAdmission()
            growingHardSameRoomCoordinator.broadcastSession(outcome.session)
        }
    }

    private fun applyIncomingSameRoomGrowingHardSession(
        decoded: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession
    ) {
        synchronized(gbStateLock) {
            val state = _uiState.value
            val current = state.growingBoardSession
            val isNewMatch = current == null || current.sessionId != decoded.sessionId
            if (!isNewMatch && !GrowingBoardSessionCodec.isNewerThan(decoded, current)) {
                return
            }
            val localPeerId = state.profile.publicKeyHex
            val localSeat = decoded.seats.firstOrNull { matchesLocalPlayerId(it.playerId, localPeerId) }?.seatIndex ?: 0
            val connMode = when (state.growingHardSameRoom.transport) {
                FfaSameRoomTransport.LAN_WIFI -> ConnectionMode.LAN_WIFI
                FfaSameRoomTransport.LOCAL_WEB_HOST -> ConnectionMode.LOCAL_WEB_HOST
                FfaSameRoomTransport.NEARBY_OFFLINE -> ConnectionMode.NEARBY_OFFLINE
                FfaSameRoomTransport.USB_DIRECT -> ConnectionMode.USB_DIRECT
            }
            val turnChanged = isNewMatch || decoded.turnNumber != current.turnNumber
            _uiState.value = state.copy(
                growingBoardSession = decoded,
                growingBoardConnectionMode = connMode,
                growingBoardLocalSeatIndex = localSeat,
                growingBoardDrafts = if (turnChanged) emptyList() else state.growingBoardDrafts,
                growingBoardBlankExchanges = if (turnChanged) emptyList() else state.growingBoardBlankExchanges,
                growingBoardPreview = if (turnChanged) null else state.growingBoardPreview,
                growingBoardBusy = if (turnChanged) false else state.growingBoardBusy
            )
        }
        warnIfGrowingBoardPacksMissing(decoded)
        recordRemotelyFinishedGrowingBoard(decoded)
    }

    private fun handleHostGrowingHardSameRoomActionRequest(
        fromPeerId: String,
        req: com.competitivewords.core.protocol.PeerMessage.FfaActionRequest
    ) {
        viewModelScope.launch(Dispatchers.Default) {
            val session = _uiState.value.growingBoardSession ?: return@launch
            if (session.sessionId != req.sessionId || session.isFinished) {
                growingHardSameRoomCoordinator.sendActionResponseToPeer(
                    fromPeerId,
                    com.competitivewords.core.protocol.PeerMessage.FfaActionResponse(
                        sessionId = req.sessionId,
                        requestId = req.requestId,
                        accepted = false,
                        errorMessage = "Match is not active."
                    )
                )
                return@launch
            }
            val seatIdx = session.seats.firstOrNull { it.playerId == fromPeerId }?.seatIndex
            if (seatIdx == null || seatIdx != session.activeSeatIndex) {
                growingHardSameRoomCoordinator.sendActionResponseToPeer(
                    fromPeerId,
                    com.competitivewords.core.protocol.PeerMessage.FfaActionResponse(
                        sessionId = req.sessionId,
                        requestId = req.requestId,
                        accepted = false,
                        errorMessage = "Wait for your turn."
                    )
                )
                return@launch
            }
            val outcome = when (req.actionKind) {
                "PLAY" -> {
                    // A blank the guest takes off the board is on their rack only once it has been exchanged.
                    val rack = MatchEngine.applyBlankExchanges(
                        session.sharedSlot().board, session.racks[seatIdx].orEmpty(), req.blankExchanges
                    )?.second.orEmpty()
                    val drafts = req.placements.mapNotNull { p ->
                        val tile = rack.firstOrNull { it.id == p.tileId } ?: return@mapNotNull null
                        DraftPlacement(p.coord, tile, p.assignedBlankSymbol)
                    }.takeIf { it.size == req.placements.size }.orEmpty()
                    growingBoardCoordinator.submitHumanPlay(
                        session = session,
                        drafts = drafts,
                        blankExchanges = req.blankExchanges,
                        seatIndex = seatIdx,
                        persistLocally = false
                    )
                }
                "SWAP" -> growingBoardCoordinator.submitHumanSwap(
                    session = session,
                    tileIds = req.swapTileIds,
                    seatIndex = seatIdx,
                    persistLocally = false
                )
                else -> null
            }
            if (outcome == null) {
                growingHardSameRoomCoordinator.sendActionResponseToPeer(
                    fromPeerId,
                    com.competitivewords.core.protocol.PeerMessage.FfaActionResponse(
                        sessionId = req.sessionId,
                        requestId = req.requestId,
                        accepted = false,
                        errorMessage = "Move rejected."
                    )
                )
                return@launch
            }
            synchronized(gbStateLock) {
                _uiState.value = _uiState.value.copy(
                    growingBoardSession = outcome.session,
                    growingBoardDrafts = emptyList(),
                    growingBoardBlankExchanges = emptyList(),
                    growingBoardPreview = null,
                    growingBoardBusy = false,
                    matchHistory = outcome.savedHistory ?: _uiState.value.matchHistory,
                    growingBoardStats = outcome.stats ?: _uiState.value.growingBoardStats
                )
            }
            growingHardSameRoomCoordinator.sendActionResponseToPeer(
                fromPeerId,
                com.competitivewords.core.protocol.PeerMessage.FfaActionResponse(
                    sessionId = outcome.session.sessionId,
                    requestId = req.requestId,
                    accepted = true,
                    boardVersion = GrowingBoardSessionCodec.syncRevision(outcome.session)
                )
            )
            growingHardSameRoomCoordinator.broadcastSession(outcome.session)
        }
    }

    private fun handleGuestGrowingHardSameRoomActionResponse(
        resp: com.competitivewords.core.protocol.PeerMessage.FfaActionResponse
    ) {
        if (gbHardGuestPendingRequestId == resp.requestId) {
            gbHardGuestPendingRequestId = null
            gbHardGuestTimeoutJob?.cancel()
            gbHardGuestTimeoutJob = null
        }
        _uiState.value = _uiState.value.copy(
            growingBoardBusy = false,
            growingBoardDrafts = if (resp.accepted) emptyList() else _uiState.value.growingBoardDrafts,
            growingBoardBlankExchanges = if (resp.accepted) emptyList() else _uiState.value.growingBoardBlankExchanges,
            growingBoardPreview = if (resp.accepted) null else _uiState.value.growingBoardPreview,
            growingHardOnlineStatus = if (!resp.accepted) resp.errorMessage else null
        )
    }

    private fun startGrowingHardGuestTimeout(requestId: String) {
        gbHardGuestTimeoutJob?.cancel()
        gbHardGuestTimeoutJob = viewModelScope.launch {
            delay(5_000L)
            if (gbHardGuestPendingRequestId == requestId) {
                gbHardGuestPendingRequestId = null
                _uiState.value = _uiState.value.copy(growingBoardBusy = false)
            }
        }
    }

    private fun handleBrowserGrowingHardPlay(
        seatIdx: Int,
        placements: List<TilePlacementInput>,
        blankExchanges: List<BlankExchange> = emptyList()
    ): WebActionResult {
        val session = _uiState.value.growingBoardSession ?: return WebActionResult(false, error = "No active match")
        if (seatIdx != session.activeSeatIndex) return WebActionResult(false, error = "Wait for your turn")
        return applyBrowserGrowingBoardPlayInternal(session, seatIdx, placements, blankExchanges)
    }

    private fun handleBrowserGrowingHardSwap(
        seatIdx: Int,
        tileIds: List<Int>
    ): WebActionResult {
        val session = _uiState.value.growingBoardSession ?: return WebActionResult(false, error = "No active match")
        if (seatIdx != session.activeSeatIndex) return WebActionResult(false, error = "Wait for your turn")
        return applyBrowserGrowingBoardSwapInternal(session, seatIdx, tileIds)
    }

    // ---- Growing Board Hard Mode: Real-Time Online Humans (Firebase Firestore) ----

    fun startObservingGrowingHardOpenRooms() {
        val repo = firestoreRepo ?: return
        if (authenticatedUid.isBlank()) return
        if (gbHardOpenRoomsJob?.isActive == true) return
        gbHardOpenRoomsJob = viewModelScope.launch {
            repo.observeOpenRooms().collect { rooms ->
                val hardRooms = rooms.filter { GrowingBoardSessionCodec.isHardGrowingBoardRoomRuleset(it.rulesetName) }
                _uiState.value = _uiState.value.copy(growingHardOpenRooms = hardRooms)
            }
        }
    }

    fun stopObservingGrowingHardOpenRooms() {
        gbHardOpenRoomsJob?.cancel()
        gbHardOpenRoomsJob = null
    }

    fun clearGrowingHardOnlineStatus() {
        _uiState.value = _uiState.value.copy(growingHardOnlineStatus = null)
    }

    fun hostOnlineGrowingHardRoom(
        maxPlayers: Int,
        mode: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode,
        decayStyle: com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle = com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle.OUTER_RING
    ) {
        val repo = firestoreRepo
        if (repo == null || authenticatedUid.isBlank()) {
            _uiState.value = _uiState.value.copy(growingHardOnlineStatus = "Sign in with Google to host online Hard Mode.")
            return
        }
        if (_uiState.value.growingHardOnlineBusy) return
        val resolvedMode = if (mode == com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COOPERATIVE) {
            com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COOPERATIVE
        } else {
            com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COMPETITIVE
        }
        val state = _uiState.value
        val modeTag = if (resolvedMode == com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COOPERATIVE) "Co-op" else "Competitive"
        val resolvedDecay = if (decayStyle == com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle.CHASE) {
            com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle.CHASE
        } else {
            com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle.OUTER_RING
        }
        val taggedRuleset = state.activeRuleset.copy(
            name = GrowingBoardSessionCodec.tagRoomRulesetName(modeTag, resolvedMode, hardModeDecay = true, decayStyle = resolvedDecay),
            boardWidth = com.competitivewords.core.engine.GrowingBoardEngine.INITIAL_BOARD_SIZE,
            boardHeight = com.competitivewords.core.engine.GrowingBoardEngine.INITIAL_BOARD_SIZE
        )
        _uiState.value = state.copy(growingHardOnlineBusy = true, growingHardOnlineStatus = null)
        viewModelScope.launch {
            val result = repo.createRoom(
                hostDisplayName = state.profile.displayName,
                hostPeerId = state.profile.publicKeyHex,
                ruleset = taggedRuleset,
                maxPlayers = maxPlayers.coerceIn(2, 4)
            )
            result.onSuccess { room ->
                attachOnlineGrowingHardRoom(room)
                _uiState.value = _uiState.value.copy(
                    growingHardOnlineRoom = room,
                    growingHardOnlineBusy = false,
                    growingHardOnlineStatus = null
                )
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    growingHardOnlineBusy = false,
                    growingHardOnlineStatus = err.localizedMessage ?: "Could not create Hard Mode room."
                )
            }
        }
    }

    fun joinOnlineGrowingHardByCode(rawCode: String) {
        val repo = firestoreRepo
        if (repo == null || authenticatedUid.isBlank()) {
            _uiState.value = _uiState.value.copy(growingHardOnlineStatus = "Sign in with Google to join online Hard Mode.")
            return
        }
        if (_uiState.value.growingHardOnlineBusy) return
        val state = _uiState.value
        _uiState.value = state.copy(growingHardOnlineBusy = true, growingHardOnlineStatus = null)
        viewModelScope.launch {
            val result = repo.joinRoomByCode(
                rawCode = rawCode,
                displayName = state.profile.displayName,
                peerId = state.profile.publicKeyHex
            )
            result.onSuccess { room ->
                attachOnlineGrowingHardRoom(room)
                _uiState.value = _uiState.value.copy(
                    growingHardOnlineRoom = room,
                    growingHardOnlineBusy = false,
                    growingHardOnlineStatus = null
                )
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    growingHardOnlineBusy = false,
                    growingHardOnlineStatus = err.localizedMessage ?: "Could not join room."
                )
            }
        }
    }

    fun joinOnlineGrowingHardRoom(roomId: String) {
        val repo = firestoreRepo
        if (repo == null || authenticatedUid.isBlank()) return
        if (_uiState.value.growingHardOnlineBusy) return
        val state = _uiState.value
        _uiState.value = state.copy(growingHardOnlineBusy = true, growingHardOnlineStatus = null)
        viewModelScope.launch {
            val result = repo.joinRoomById(
                roomId = roomId,
                displayName = state.profile.displayName,
                peerId = state.profile.publicKeyHex
            )
            result.onSuccess { room ->
                attachOnlineGrowingHardRoom(room)
                _uiState.value = _uiState.value.copy(
                    growingHardOnlineRoom = room,
                    growingHardOnlineBusy = false,
                    growingHardOnlineStatus = null
                )
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    growingHardOnlineBusy = false,
                    growingHardOnlineStatus = err.localizedMessage ?: "Could not join room."
                )
            }
        }
    }

    fun leaveOnlineGrowingHardRoom() {
        val room = _uiState.value.growingHardOnlineRoom
        detachOnlineGrowingHardListeners()
        synchronized(gbStateLock) {
            _uiState.value = _uiState.value.copy(
                growingHardOnlineRoom = null,
                growingHardOnlineBusy = false,
                growingHardOnlineStatus = null,
                growingBoardSession = null,
                growingBoardConnectionMode = ConnectionMode.PASS_AND_PLAY,
                growingBoardLocalSeatIndex = null,
                growingBoardDrafts = emptyList(),
                growingBoardBlankExchanges = emptyList(),
                growingBoardPreview = null,
                growingBoardBusy = false
            )
        }
        val repo = firestoreRepo
        if (room != null && repo != null && room.status == RoomStatus.WAITING) {
            viewModelScope.launch {
                repo.leaveWaitingRoom(room.id)
            }
        }
    }

    fun startOnlineGrowingHardMatch() {
        val repo = firestoreRepo ?: return
        val room = _uiState.value.growingHardOnlineRoom ?: return
        if (room.hostUid != authenticatedUid) return
        if (room.members.size < 2) {
            _uiState.value = _uiState.value.copy(growingHardOnlineStatus = "Wait for at least 1 other player to join.")
            return
        }
        if (_uiState.value.growingHardOnlineBusy) return
        val mode = if (GrowingBoardSessionCodec.isCoopGrowingBoardRoomRuleset(room.rulesetName)) {
            com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COOPERATIVE
        } else {
            com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COMPETITIVE
        }
        val roomDecayStyle = GrowingBoardSessionCodec.decayStyleForRoomRuleset(room.rulesetName)
            .takeIf { it != com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle.NONE }
            ?: com.competitivewords.core.engine.GrowingBoardEngine.DecayStyle.OUTER_RING
        val baseRuleset = _uiState.value.activeRuleset
        val seats = room.members.mapIndexed { idx, m ->
            PlayerSeat(idx, m.uid, m.displayName, PlayerKind.HUMAN)
        }
        val newSessionId = "gbh-${UUID.randomUUID().toString().take(8)}"
        _uiState.value = _uiState.value.copy(growingHardOnlineBusy = true, growingHardOnlineStatus = null)
        viewModelScope.launch(Dispatchers.Default) {
            val outcome = growingBoardCoordinator.startMultiplayerSession(
                mode = mode,
                baseRuleset = baseRuleset,
                seats = seats,
                showAllRacks = (mode == com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode.COOPERATIVE),
                hardModeDecay = true,
                sessionId = newSessionId,
                decayStyle = roomDecayStyle
            )
            val taggedRuleset = outcome.session.ruleset.copy(name = room.rulesetName)
            val taggedSession = outcome.session.copy(ruleset = taggedRuleset)
            val scoresSummary = GrowingBoardSessionCodec.buildScoresSummary(taggedSession)
            val snapshotJson = GrowingBoardSessionCodec.encode(taggedSession)
            val activeSeat = taggedSession.activeSeat()
            val startRes = repo.startRoomMatch(
                roomId = room.id,
                matchId = taggedSession.sessionId,
                ruleset = taggedRuleset,
                activeTurnUid = activeSeat.playerId,
                activeTurnName = activeSeat.displayName,
                scoresSummary = scoresSummary
            )
            if (startRes.isFailure) {
                _uiState.value = _uiState.value.copy(
                    growingHardOnlineBusy = false,
                    growingHardOnlineStatus = startRes.exceptionOrNull()?.localizedMessage ?: "Failed to start match."
                )
                return@launch
            }
            val snapRes = repo.saveRoomSnapshot(
                roomId = room.id,
                memberUids = room.memberUids,
                matchId = taggedSession.sessionId,
                turnNumber = GrowingBoardSessionCodec.syncRevision(taggedSession),
                activeTurnUid = activeSeat.playerId,
                activeTurnName = activeSeat.displayName,
                status = RoomStatus.IN_PROGRESS,
                scoresSummary = scoresSummary,
                snapshotJson = snapshotJson
            )
            if (snapRes.isFailure) {
                _uiState.value = _uiState.value.copy(
                    growingHardOnlineBusy = false,
                    growingHardOnlineStatus = snapRes.exceptionOrNull()?.localizedMessage ?: "Failed to publish match board."
                )
                return@launch
            }
            val localSeat = resolveCloudGrowingBoardLocalSeat(room, taggedSession)
            synchronized(gbStateLock) {
                _uiState.value = _uiState.value.copy(
                    growingBoardSession = taggedSession,
                    growingBoardConnectionMode = ConnectionMode.FIREBASE_CLOUD,
                    growingBoardLocalSeatIndex = localSeat,
                    growingBoardDrafts = emptyList(),
                    growingBoardBlankExchanges = emptyList(),
                    growingBoardPreview = null,
                    growingHardOnlineBusy = false,
                    growingHardOnlineStatus = null
                )
            }
            attachOnlineGrowingHardSnapshot(room.id)
        }
    }

    private fun publishOnlineGrowingHardSnapshot(
        room: MultiplayerRoomDoc,
        session: com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession
    ) {
        val repo = firestoreRepo ?: return
        val activeSeat = session.activeSeat()
        val scoresSummary = GrowingBoardSessionCodec.buildScoresSummary(session)
        val snapshotJson = GrowingBoardSessionCodec.encode(session)
        val rev = GrowingBoardSessionCodec.syncRevision(session)
        val statusStr = if (session.isFinished) RoomStatus.FINISHED else RoomStatus.IN_PROGRESS
        viewModelScope.launch {
            if (session.isFinished) {
                // The final snapshot and the room's FINISHED status commit together. It is the last write
                // of the match, so a failure is retried and then reported rather than dropped.
                var published = false
                for (waitMs in longArrayOf(0L, 2_000L, 8_000L)) {
                    if (waitMs > 0L) delay(waitMs)
                    published = repo.publishTurnState(
                        roomId = room.id,
                        memberUids = room.memberUids,
                        matchId = session.sessionId,
                        turnNumber = rev,
                        activeTurnUid = "",
                        activeTurnName = "",
                        snapshotStatus = statusStr,
                        scoresSummary = scoresSummary,
                        snapshotJson = snapshotJson,
                        finished = true
                    ).isSuccess
                    if (published) break
                }
                if (!published) {
                    val message = res().getString(R.string.growing_hard_finish_publish_failed)
                    _uiState.value = _uiState.value.copy(growingHardOnlineStatus = message)
                    postStatus(message)
                }
            } else {
                repo.saveRoomSnapshot(
                    roomId = room.id,
                    memberUids = room.memberUids,
                    matchId = session.sessionId,
                    turnNumber = rev,
                    activeTurnUid = activeSeat.playerId,
                    activeTurnName = activeSeat.displayName,
                    status = statusStr,
                    scoresSummary = scoresSummary,
                    snapshotJson = snapshotJson
                )
            }
        }
    }

    private fun detachOnlineGrowingHardListeners() {
        gbHardRoomDocJob?.cancel()
        gbHardRoomDocJob = null
        gbHardSnapshotJob?.cancel()
        gbHardSnapshotJob = null
    }

    private fun attachOnlineGrowingHardRoom(initialRoom: MultiplayerRoomDoc) {
        val repo = firestoreRepo ?: return
        detachOnlineGrowingHardListeners()
        gbHardRoomDocJob = viewModelScope.launch {
            repo.observeRoom(initialRoom.id).collect { updated ->
                if (updated == null) {
                    detachOnlineGrowingHardListeners()
                    _uiState.value = _uiState.value.copy(
                        growingHardOnlineRoom = null,
                        growingBoardSession = null,
                        growingBoardDrafts = emptyList(),
                        growingBoardBlankExchanges = emptyList(),
                        growingBoardPreview = null,
                        growingHardOnlineStatus = "Online room was closed by the host."
                    )
                    return@collect
                }
                _uiState.value = _uiState.value.copy(growingHardOnlineRoom = updated)
                if (updated.status != RoomStatus.WAITING && gbHardSnapshotJob?.isActive != true) {
                    attachOnlineGrowingHardSnapshot(updated.id)
                }
            }
        }
        if (initialRoom.status != RoomStatus.WAITING) {
            attachOnlineGrowingHardSnapshot(initialRoom.id)
        }
    }

    private fun attachOnlineGrowingHardSnapshot(roomId: String) {
        val repo = firestoreRepo ?: return
        if (gbHardSnapshotJob?.isActive == true) return
        gbHardSnapshotJob = viewModelScope.launch(Dispatchers.Default) {
            var attempts = 0
            while (attempts < 6) {
                val snap = repo.loadRoomSnapshot(roomId).getOrNull()
                if (snap != null && snap.snapshotJson.isNotBlank()) {
                    applyIncomingOnlineGrowingHardSnapshot(snap.snapshotJson)
                    break
                }
                attempts++
                delay(350L)
            }
            repo.observeRoomSnapshot(roomId).collect { doc ->
                val json = doc?.snapshotJson ?: return@collect
                if (json.isNotBlank()) {
                    applyIncomingOnlineGrowingHardSnapshot(json)
                }
            }
        }
    }

    private fun applyIncomingOnlineGrowingHardSnapshot(snapshotJson: String) {
        if (!GrowingBoardSessionCodec.isGrowingBoardSnapshot(snapshotJson)) return
        val decoded = GrowingBoardSessionCodec.decode(snapshotJson, _uiState.value.installedLexicons) ?: return
        synchronized(gbStateLock) {
            val state = _uiState.value
            val current = state.growingBoardSession
            val isNewMatch = current == null || current.sessionId != decoded.sessionId
            if (!isNewMatch && !GrowingBoardSessionCodec.isNewerThan(decoded, current)) {
                return
            }
            val room = state.growingHardOnlineRoom ?: return
            val localSeat = resolveCloudGrowingBoardLocalSeat(room, decoded)
            val turnChanged = isNewMatch || decoded.turnNumber != current.turnNumber
            _uiState.value = state.copy(
                growingBoardSession = decoded,
                growingBoardConnectionMode = ConnectionMode.FIREBASE_CLOUD,
                growingBoardLocalSeatIndex = localSeat,
                growingBoardDrafts = if (turnChanged) emptyList() else state.growingBoardDrafts,
                growingBoardBlankExchanges = if (turnChanged) emptyList() else state.growingBoardBlankExchanges,
                growingBoardPreview = if (turnChanged) null else state.growingBoardPreview,
                growingBoardBusy = if (turnChanged) false else state.growingBoardBusy
            )
        }
        warnIfGrowingBoardPacksMissing(decoded)
        recordRemotelyFinishedGrowingBoard(decoded)
    }

    fun buildGrowingBoardReplayEntry(slotKey: Int? = null): MatchHistoryEntry? {
        val session = _uiState.value.growingBoardSession ?: return null
        return if (slotKey != null) {
            growingBoardCoordinator.buildHistoryEntryForSlot(session, slotKey)
        } else {
            growingBoardCoordinator.buildHistoryEntryForSlot(session)
        }
    }

    // ---- Free-for-All Mode (Real-Time, No Turns — vs Bots & Real-Time Online Humans) ----

    private fun localFfaSeatIndex(
        session: com.competitivewords.core.engine.FreeForAllEngine.FreeForAllSession
    ): Int {
        val state = _uiState.value
        val id = when {
            state.ffaOnlineRoom != null -> state.authenticatedUid.ifBlank { null }
            state.ffaSameRoom.isActive -> state.profile.publicKeyHex.ifBlank { null }
            else -> state.authenticatedUid.ifBlank { null }
        }
        return session.seatIndexForPlayer(id)
    }

    // ---- Same-Room Real-Time Free-for-All Controls (LAN Wi-Fi, Local Web Host, Nearby Offline, USB Direct) ----

    fun selectFfaSameRoomTransport(transport: FfaSameRoomTransport) {
        ffaSameRoomCoordinator.selectTransport(transport)
    }

    fun setFfaWebHostRequirePin(requirePin: Boolean) {
        ffaSameRoomCoordinator.setWebHostRequirePin(requirePin)
    }

    fun regenerateFfaWebHostPin() {
        ffaSameRoomCoordinator.regenerateWebHostPin()
    }

    fun startFfaLanHost(maxPlayers: Int, growingBoard: Boolean, boardSizeOverride: Int?) {
        detachOnlineFfaListeners()
        _uiState.value = _uiState.value.copy(ffaOnlineRoom = null, ffaOnlineStatus = null)
        ffaSameRoomCoordinator.startLanHost(maxPlayers, growingBoard, boardSizeOverride)
    }

    fun startFfaLanDiscovery() {
        detachOnlineFfaListeners()
        _uiState.value = _uiState.value.copy(ffaOnlineRoom = null, ffaOnlineStatus = null)
        ffaSameRoomCoordinator.startLanDiscovery()
    }

    fun connectFfaLanHost(host: String, port: Int) {
        detachOnlineFfaListeners()
        _uiState.value = _uiState.value.copy(ffaOnlineRoom = null, ffaOnlineStatus = null)
        ffaSameRoomCoordinator.connectToLanHost(host, port)
    }

    fun startFfaLocalWebHost(maxPlayers: Int, growingBoard: Boolean, boardSizeOverride: Int?) {
        detachOnlineFfaListeners()
        _uiState.value = _uiState.value.copy(ffaOnlineRoom = null, ffaOnlineStatus = null)
        ffaSameRoomCoordinator.startLocalWebHost(maxPlayers, growingBoard, boardSizeOverride)
    }

    fun startFfaNearbyHost(maxPlayers: Int, growingBoard: Boolean, boardSizeOverride: Int?) {
        detachOnlineFfaListeners()
        _uiState.value = _uiState.value.copy(ffaOnlineRoom = null, ffaOnlineStatus = null)
        ffaSameRoomCoordinator.startNearbyHost(maxPlayers, growingBoard, boardSizeOverride)
    }

    fun startFfaNearbyDiscovery() {
        detachOnlineFfaListeners()
        _uiState.value = _uiState.value.copy(ffaOnlineRoom = null, ffaOnlineStatus = null)
        ffaSameRoomCoordinator.startNearbyDiscovery()
    }

    fun joinFfaNearbyEndpoint(endpointId: String) {
        ffaSameRoomCoordinator.joinNearbyEndpoint(endpointId)
    }

    fun startFfaUsbHost(maxPlayers: Int, growingBoard: Boolean, boardSizeOverride: Int?) {
        detachOnlineFfaListeners()
        _uiState.value = _uiState.value.copy(ffaOnlineRoom = null, ffaOnlineStatus = null)
        ffaSameRoomCoordinator.startUsbHost(maxPlayers, growingBoard, boardSizeOverride)
    }

    fun connectFfaUsbHost(hostIp: String, port: Int = com.competitivewords.app.network.UsbDirectTransport.DEFAULT_USB_TCP_PORT) {
        detachOnlineFfaListeners()
        _uiState.value = _uiState.value.copy(ffaOnlineRoom = null, ffaOnlineStatus = null)
        ffaSameRoomCoordinator.connectUsbHost(hostIp, port)
    }

    fun leaveFfaSameRoom() {
        ffaGuestTimeoutJob?.cancel()
        ffaGuestTimeoutJob = null
        ffaGuestPendingRequestId = null
        if (ffaSameRoomInitialized) {
            ffaSameRoomCoordinator.stopAll(preserveTransport = true)
        }
        synchronized(ffaStateLock) {
            _uiState.value = _uiState.value.copy(
                freeForAllSession = null,
                freeForAllDrafts = emptyList(),
                freeForAllBlankExchanges = emptyList(),
                freeForAllPreview = null,
                freeForAllBusy = false,
                freeForAllPaused = false,
                ffaOnlineStatus = null
            )
        }
    }

    fun startFfaSameRoomMatch() {
        val sr = _uiState.value.ffaSameRoom
        if (!sr.isActive || !sr.isHost || sr.players.size < 2 || _uiState.value.freeForAllBusy) return
        val baseRuleset = _uiState.value.activeRuleset
        val humanPlayers = ffaSameRoomCoordinator.captureRosterAndCloseAdmission()
            .map { it.playerId to it.displayName }
        _uiState.value = _uiState.value.copy(freeForAllBusy = true, ffaOnlineStatus = null)
        viewModelScope.launch(Dispatchers.Default) {
            val session = try {
                freeForAllCoordinator.startMultiplayerSession(
                    baseRuleset = baseRuleset,
                    humanPlayers = humanPlayers,
                    growingBoard = sr.growingBoard,
                    boardSizeOverride = if (sr.growingBoard) null else sr.boardSizeOverride
                )
            } catch (e: Exception) {
                ffaSameRoomCoordinator.reopenAdmission()
                _uiState.value = _uiState.value.copy(freeForAllBusy = false)
                if (e is kotlinx.coroutines.CancellationException) throw e
                postStatus(res().getString(R.string.status_match_start_failed, e.message ?: e.javaClass.simpleName))
                return@launch
            }
            synchronized(ffaStateLock) {
                ffaSavedFinishedSessionId = null
                _uiState.value = _uiState.value.copy(
                    freeForAllSession = session,
                    freeForAllDrafts = emptyList(),
                    freeForAllBlankExchanges = emptyList(),
                    freeForAllPreview = null,
                    freeForAllBusy = false,
                    freeForAllPaused = false
                )
            }
            // The session now decides who may join (only its own seats while it runs).
            ffaSameRoomCoordinator.reopenAdmission()
            ffaSameRoomCoordinator.broadcastSession(session)
        }
    }

    /** Clears a finished game but keeps the same-room players connected for another. */
    fun returnToFfaSameRoomLobby() {
        if (!_uiState.value.ffaSameRoom.isActive) return
        synchronized(ffaStateLock) {
            if (_uiState.value.freeForAllSession?.isFinished == false) return
            _uiState.value = _uiState.value.copy(
                freeForAllSession = null,
                freeForAllDrafts = emptyList(),
                freeForAllBlankExchanges = emptyList(),
                freeForAllPreview = null,
                freeForAllBusy = false,
                freeForAllPaused = false
            )
        }
    }

    fun rematchFfaSameRoom() {
        val sr = _uiState.value.ffaSameRoom
        if (!sr.isActive || !sr.isHost || sr.players.size < 2) return
        startFfaSameRoomMatch()
    }

    private fun applyIncomingSameRoomFfaSession(
        decoded: com.competitivewords.core.engine.FreeForAllEngine.FreeForAllSession
    ) {
        synchronized(ffaStateLock) {
            val state = _uiState.value
            val current = state.freeForAllSession
            val isNewMatch = current == null || current.sessionId != decoded.sessionId
            if (!isNewMatch && decoded.boardVersion < current.boardVersion) {
                return
            }
            val seatIdx = localFfaSeatIndex(decoded)
            val update = if (isNewMatch) {
                FreeForAllCoordinator.TickDraftUpdate(emptyList(), emptyList(), null)
            } else {
                freeForAllCoordinator.reconcileDraftsAfterRemoteUpdate(
                    prevSession = current,
                    nextSession = decoded,
                    seatIndex = seatIdx,
                    currentDrafts = state.freeForAllDrafts,
                    currentBlankExchanges = state.freeForAllBlankExchanges
                )
            }
            val nextCollisionSeq = if (update.collidedDraftCount > 0) {
                state.freeForAllCollisionSeq + 1
            } else {
                state.freeForAllCollisionSeq
            }
            val updatedHistory = if (decoded.isFinished && ffaSavedFinishedSessionId != decoded.sessionId) {
                ffaSavedFinishedSessionId = decoded.sessionId
                freeForAllCoordinator.saveFinishedSession(decoded)
            } else {
                state.matchHistory
            }
            _uiState.value = state.copy(
                freeForAllSession = decoded,
                freeForAllDrafts = update.drafts,
                freeForAllBlankExchanges = update.blankExchanges,
                freeForAllPreview = update.preview,
                freeForAllCollisionSeq = nextCollisionSeq,
                freeForAllPaused = false,
                matchHistory = updatedHistory
            )
        }
    }

    private fun handleSameRoomHostActionRequest(
        fromPeerId: String,
        req: com.competitivewords.core.protocol.PeerMessage.FfaActionRequest
    ) {
        viewModelScope.launch(Dispatchers.Default) {
            var broadcastNext: com.competitivewords.core.engine.FreeForAllEngine.FreeForAllSession? = null
            var response: com.competitivewords.core.protocol.PeerMessage.FfaActionResponse
            var latestForResync: com.competitivewords.core.engine.FreeForAllEngine.FreeForAllSession? = null

            synchronized(ffaStateLock) {
                val state = _uiState.value
                val latest = state.freeForAllSession
                if (latest == null || latest.sessionId != req.sessionId || latest.isFinished) {
                    latestForResync = latest
                    response = com.competitivewords.core.protocol.PeerMessage.FfaActionResponse(
                        sessionId = req.sessionId,
                        requestId = req.requestId,
                        accepted = false,
                        errorMessage = "Match is not active.",
                        boardVersion = latest?.boardVersion ?: 0
                    )
                } else {
                    val seat = latest.seats.firstOrNull { it.playerId == fromPeerId }
                    if (seat == null) {
                        response = com.competitivewords.core.protocol.PeerMessage.FfaActionResponse(
                            sessionId = req.sessionId,
                            requestId = req.requestId,
                            accepted = false,
                            errorMessage = "Unknown player seat.",
                            boardVersion = latest.boardVersion
                        )
                    } else if (
                        req.placements.size > 32 ||
                        req.blankExchanges.size > 8 ||
                        req.swapTileIds.size > 32
                    ) {
                        response = com.competitivewords.core.protocol.PeerMessage.FfaActionResponse(
                            sessionId = req.sessionId,
                            requestId = req.requestId,
                            accepted = false,
                            errorMessage = "Action request exceeds size limits.",
                            boardVersion = latest.boardVersion
                        )
                    } else {
                        when (req.actionKind) {
                            "PLAY" -> {
                                val ringShift = ((latest.board.width - req.expectedBoardWidth) / 2).coerceAtLeast(0)
                                val exchanges = if (ringShift > 0) {
                                    req.blankExchanges.map { it.copy(boardCoord = Coord(it.boardCoord.x + ringShift, it.boardCoord.y + ringShift)) }
                                } else {
                                    req.blankExchanges
                                }
                                // A blank the guest takes off the board is on their rack only once it has been exchanged.
                                val rackById = MatchEngine.applyBlankExchanges(
                                    latest.board, latest.rackForSeat(seat.seatIndex), exchanges
                                )?.second.orEmpty().associateBy { it.id }
                                val drafts = req.placements.mapNotNull { p ->
                                    val tile = rackById[p.tileId] ?: return@mapNotNull null
                                    val coord = if (ringShift > 0) Coord(p.coord.x + ringShift, p.coord.y + ringShift) else p.coord
                                    DraftPlacement(coord, tile, p.assignedBlankSymbol)
                                }
                                val next = if (drafts.size == req.placements.size && drafts.isNotEmpty()) {
                                    freeForAllCoordinator.applyPlayForTransaction(latest, seat.seatIndex, drafts, exchanges)
                                } else {
                                    null
                                }
                                if (next == null) {
                                    latestForResync = latest
                                    response = com.competitivewords.core.protocol.PeerMessage.FfaActionResponse(
                                        sessionId = req.sessionId,
                                        requestId = req.requestId,
                                        accepted = false,
                                        collision = true,
                                        errorMessage = "Spot taken or move no longer valid.",
                                        boardVersion = latest.boardVersion
                                    )
                                } else {
                                    applyRemoteCommitToHostStateLocked(latest, next)
                                    broadcastNext = next
                                    response = com.competitivewords.core.protocol.PeerMessage.FfaActionResponse(
                                        sessionId = req.sessionId,
                                        requestId = req.requestId,
                                        accepted = true,
                                        boardVersion = next.boardVersion
                                    )
                                }
                            }
                            "SWAP" -> {
                                val next = freeForAllCoordinator.applySwapForTransaction(latest, seat.seatIndex, req.swapTileIds)
                                if (next == null) {
                                    latestForResync = latest
                                    response = com.competitivewords.core.protocol.PeerMessage.FfaActionResponse(
                                        sessionId = req.sessionId,
                                        requestId = req.requestId,
                                        accepted = false,
                                        errorMessage = "Could not swap those tiles.",
                                        boardVersion = latest.boardVersion
                                    )
                                } else {
                                    applyRemoteCommitToHostStateLocked(latest, next)
                                    broadcastNext = next
                                    response = com.competitivewords.core.protocol.PeerMessage.FfaActionResponse(
                                        sessionId = req.sessionId,
                                        requestId = req.requestId,
                                        accepted = true,
                                        boardVersion = next.boardVersion
                                    )
                                }
                            }
                            "FINISH" -> {
                                val ended = com.competitivewords.core.engine.FreeForAllEngine.finishSession(
                                    latest,
                                    "Match ended by ${seat.displayName}"
                                )
                                applyRemoteCommitToHostStateLocked(latest, ended)
                                broadcastNext = ended
                                response = com.competitivewords.core.protocol.PeerMessage.FfaActionResponse(
                                    sessionId = req.sessionId,
                                    requestId = req.requestId,
                                    accepted = true,
                                    boardVersion = ended.boardVersion
                                )
                            }
                            else -> {
                                response = com.competitivewords.core.protocol.PeerMessage.FfaActionResponse(
                                    sessionId = req.sessionId,
                                    requestId = req.requestId,
                                    accepted = false,
                                    errorMessage = "Unsupported action.",
                                    boardVersion = latest.boardVersion
                                )
                            }
                        }
                    }
                }
            }

            ffaSameRoomCoordinator.sendActionResponseToPeer(fromPeerId, response)
            if (broadcastNext != null) {
                ffaSameRoomCoordinator.broadcastSession(broadcastNext)
            } else if (latestForResync != null) {
                ffaSameRoomCoordinator.sendSnapshotToPeer(fromPeerId, latestForResync)
            }
        }
    }

    private fun handleSameRoomGuestActionResponse(
        resp: com.competitivewords.core.protocol.PeerMessage.FfaActionResponse
    ) {
        if (ffaGuestPendingRequestId != resp.requestId) return
        ffaGuestPendingRequestId = null
        ffaGuestTimeoutJob?.cancel()
        ffaGuestTimeoutJob = null
        synchronized(ffaStateLock) {
            val state = _uiState.value
            if (resp.accepted) {
                if (sfxEnabled()) GameSoundEffects.playWordScored(false)
                _uiState.value = state.copy(
                    freeForAllDrafts = emptyList(),
                    freeForAllBlankExchanges = emptyList(),
                    freeForAllPreview = null,
                    freeForAllBusy = false,
                    ffaOnlineStatus = null
                )
            } else {
                _uiState.value = state.copy(
                    freeForAllBusy = false,
                    freeForAllCollisionSeq = if (resp.collision) state.freeForAllCollisionSeq + 1 else state.freeForAllCollisionSeq,
                    ffaOnlineStatus = if (resp.collision) null else resp.errorMessage
                )
            }
        }
    }

    private fun handleSameRoomBrowserPlay(
        seatIndex: Int,
        placements: List<TilePlacementInput>,
        blankExchanges: List<BlankExchange> = emptyList()
    ): com.competitivewords.app.network.WebActionResult {
        var broadcastNext: com.competitivewords.core.engine.FreeForAllEngine.FreeForAllSession? = null
        val result: com.competitivewords.app.network.WebActionResult = synchronized(ffaStateLock) {
            val latest = _uiState.value.freeForAllSession
                ?: return@synchronized com.competitivewords.app.network.WebActionResult(false, error = "No active match")
            if (latest.isFinished) {
                return@synchronized com.competitivewords.app.network.WebActionResult(false, error = "Match is finished")
            }
            val baseRack = latest.rackForSeat(seatIndex)
            val effRack = if (blankExchanges.isNotEmpty()) {
                MatchEngine.applyBlankExchanges(latest.board, baseRack, blankExchanges)?.second ?: baseRack
            } else {
                baseRack
            }
            val rackById = effRack.associateBy { it.id }
            val drafts = placements.mapNotNull { p ->
                val tile = rackById[p.tileId] ?: return@mapNotNull null
                DraftPlacement(p.coord, tile, p.assignedBlankSymbol)
            }
            if (drafts.size != placements.size || drafts.isEmpty()) {
                return@synchronized com.competitivewords.app.network.WebActionResult(false, error = "Spot taken or tile unavailable — try again!")
            }
            val next = freeForAllCoordinator.applyPlayForTransaction(latest, seatIndex, drafts, blankExchanges)
            if (next == null) {
                return@synchronized com.competitivewords.app.network.WebActionResult(false, error = "Spot taken or invalid word — board refreshed!")
            }
            applyRemoteCommitToHostStateLocked(latest, next)
            broadcastNext = next
            val lastRecord = next.turnHistory.lastOrNull()
            com.competitivewords.app.network.WebActionResult(
                ok = true,
                scoreDelta = lastRecord?.scoreDelta ?: 0,
                formedWords = lastRecord?.formedWords?.map { it.word }.orEmpty()
            )
        }
        if (broadcastNext != null) {
            ffaSameRoomCoordinator.broadcastSession(broadcastNext)
        }
        return result
    }

    private fun handleSameRoomBrowserSwap(
        seatIndex: Int,
        tileIds: List<Int>
    ): com.competitivewords.app.network.WebActionResult {
        var broadcastNext: com.competitivewords.core.engine.FreeForAllEngine.FreeForAllSession? = null
        val result: com.competitivewords.app.network.WebActionResult = synchronized(ffaStateLock) {
            val latest = _uiState.value.freeForAllSession
                ?: return@synchronized com.competitivewords.app.network.WebActionResult(false, error = "No active match")
            if (latest.isFinished) {
                return@synchronized com.competitivewords.app.network.WebActionResult(false, error = "Match is finished")
            }
            val next = freeForAllCoordinator.applySwapForTransaction(latest, seatIndex, tileIds)
                ?: return@synchronized com.competitivewords.app.network.WebActionResult(false, error = "Could not swap selected tiles.")
            applyRemoteCommitToHostStateLocked(latest, next)
            broadcastNext = next
            com.competitivewords.app.network.WebActionResult(ok = true)
        }
        if (broadcastNext != null) {
            ffaSameRoomCoordinator.broadcastSession(broadcastNext)
        }
        return result
    }

    /** Caller must hold [ffaStateLock]. Reconciles Host's local drafts after a remote player commits. */
    private fun applyRemoteCommitToHostStateLocked(
        prevSession: com.competitivewords.core.engine.FreeForAllEngine.FreeForAllSession,
        nextSession: com.competitivewords.core.engine.FreeForAllEngine.FreeForAllSession
    ) {
        val state = _uiState.value
        val hostSeatIdx = localFfaSeatIndex(nextSession)
        val update = freeForAllCoordinator.reconcileDraftsAfterRemoteUpdate(
            prevSession = prevSession,
            nextSession = nextSession,
            seatIndex = hostSeatIdx,
            currentDrafts = state.freeForAllDrafts,
            currentBlankExchanges = state.freeForAllBlankExchanges
        )
        val nextCollisionSeq = if (update.collidedDraftCount > 0) {
            state.freeForAllCollisionSeq + 1
        } else {
            state.freeForAllCollisionSeq
        }
        val updatedHistory = if (nextSession.isFinished && ffaSavedFinishedSessionId != nextSession.sessionId) {
            ffaSavedFinishedSessionId = nextSession.sessionId
            freeForAllCoordinator.saveFinishedSession(nextSession)
        } else {
            state.matchHistory
        }
        _uiState.value = state.copy(
            freeForAllSession = nextSession,
            freeForAllDrafts = update.drafts,
            freeForAllBlankExchanges = update.blankExchanges,
            freeForAllPreview = update.preview,
            freeForAllCollisionSeq = nextCollisionSeq,
            matchHistory = updatedHistory
        )
    }

    private fun startFfaGuestActionTimeout(requestId: String) {
        ffaGuestTimeoutJob?.cancel()
        ffaGuestTimeoutJob = viewModelScope.launch {
            kotlinx.coroutines.delay(6_000L)
            if (ffaGuestPendingRequestId == requestId) {
                ffaGuestPendingRequestId = null
                _uiState.value = _uiState.value.copy(
                    freeForAllBusy = false,
                    ffaOnlineStatus = "Host did not respond in time. Try again."
                )
            }
        }
    }

    fun startFreeForAllSession(
        botCount: Int = 1,
        aiTier: Int = _uiState.value.quickPlaySettings.aiTier,
        growingBoard: Boolean = false,
        boardSizeOverride: Int? = null
    ) {
        if (_uiState.value.freeForAllBusy) return
        recordAchievementProgress { it.copy(ffaMatchesPlayed = it.ffaMatchesPlayed + 1) }
        detachOnlineFfaListeners()
        if (ffaSameRoomInitialized) ffaSameRoomCoordinator.stopAll(preserveTransport = true)
        val ruleset = _uiState.value.activeRuleset
        val localName = _uiState.value.profile.displayName
        _uiState.value = _uiState.value.copy(
            freeForAllBusy = true,
            freeForAllDrafts = emptyList(),
            freeForAllBlankExchanges = emptyList(),
            freeForAllPreview = null,
            freeForAllPaused = false,
            ffaOnlineRoom = null,
            ffaOnlineStatus = null
        )
        viewModelScope.launch(Dispatchers.Default) {
            val outcome = synchronized(ffaStateLock) {
                freeForAllCoordinator.startSession(
                    baseRuleset = ruleset,
                    humanName = localName,
                    botCount = botCount,
                    aiTier = aiTier,
                    growingBoard = growingBoard,
                    boardSizeOverride = boardSizeOverride
                )
            }
            _uiState.value = _uiState.value.copy(
                freeForAllSession = outcome.session,
                freeForAllDrafts = emptyList(),
                freeForAllBlankExchanges = emptyList(),
                freeForAllPreview = null,
                freeForAllBusy = false,
                freeForAllPaused = false
            )
        }
    }

    fun startObservingFfaOpenRooms() {
        val repo = firestoreRepo ?: return
        if (authenticatedUid.isBlank()) return
        if (ffaOpenRoomsJob?.isActive == true) return
        ffaOpenRoomsJob = viewModelScope.launch {
            repo.observeOpenRooms().collect { rooms ->
                val ffaRooms = rooms.filter { FreeForAllSessionCodec.isFfaRoomRuleset(it.rulesetName) }
                _uiState.value = _uiState.value.copy(ffaOpenRooms = ffaRooms)
            }
        }
    }

    fun stopObservingFfaOpenRooms() {
        ffaOpenRoomsJob?.cancel()
        ffaOpenRoomsJob = null
    }

    fun clearFfaOnlineStatus() {
        _uiState.value = _uiState.value.copy(ffaOnlineStatus = null)
    }

    fun hostOnlineFreeForAllRoom(
        maxPlayers: Int,
        growingBoard: Boolean,
        boardSizeOverride: Int?
    ) {
        val repo = firestoreRepo
        if (repo == null || authenticatedUid.isBlank()) {
            _uiState.value = _uiState.value.copy(ffaOnlineStatus = "Sign in with Google to host online Free-for-All.")
            return
        }
        if (_uiState.value.ffaOnlineBusy) return
        val state = _uiState.value
        val targetSize = when {
            growingBoard -> com.competitivewords.core.engine.GrowingBoardEngine.INITIAL_BOARD_SIZE
            boardSizeOverride != null -> boardSizeOverride.coerceIn(7, 21)
            else -> state.activeRuleset.boardWidth
        }
        val modeTag = if (growingBoard) "Growing" else "${targetSize}×${targetSize}"
        val taggedRuleset = state.activeRuleset.copy(
            name = "${FreeForAllSessionCodec.FFA_RULESET_PREFIX}$modeTag",
            boardWidth = targetSize,
            boardHeight = targetSize
        )
        _uiState.value = state.copy(ffaOnlineBusy = true, ffaOnlineStatus = null)
        viewModelScope.launch {
            val result = repo.createRoom(
                hostDisplayName = state.profile.displayName,
                hostPeerId = state.profile.publicKeyHex,
                ruleset = taggedRuleset,
                maxPlayers = maxPlayers.coerceIn(2, 4)
            )
            result.onSuccess { room ->
                attachOnlineFfaRoom(room)
                _uiState.value = _uiState.value.copy(
                    ffaOnlineRoom = room,
                    ffaOnlineBusy = false,
                    ffaOnlineStatus = null
                )
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    ffaOnlineBusy = false,
                    ffaOnlineStatus = err.localizedMessage ?: "Could not create online Free-for-All room."
                )
            }
        }
    }

    fun joinOnlineFreeForAllByCode(rawCode: String) {
        val repo = firestoreRepo
        if (repo == null || authenticatedUid.isBlank()) {
            _uiState.value = _uiState.value.copy(ffaOnlineStatus = "Sign in with Google to join online Free-for-All.")
            return
        }
        if (_uiState.value.ffaOnlineBusy) return
        val state = _uiState.value
        _uiState.value = state.copy(ffaOnlineBusy = true, ffaOnlineStatus = null)
        viewModelScope.launch {
            val result = repo.joinRoomByCode(
                rawCode = rawCode,
                displayName = state.profile.displayName,
                peerId = state.profile.publicKeyHex
            )
            result.onSuccess { room ->
                attachOnlineFfaRoom(room)
                _uiState.value = _uiState.value.copy(
                    ffaOnlineRoom = room,
                    ffaOnlineBusy = false,
                    ffaOnlineStatus = null
                )
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    ffaOnlineBusy = false,
                    ffaOnlineStatus = err.localizedMessage ?: "Could not join room."
                )
            }
        }
    }

    fun joinOnlineFreeForAllRoom(roomId: String) {
        val repo = firestoreRepo
        if (repo == null || authenticatedUid.isBlank()) return
        if (_uiState.value.ffaOnlineBusy) return
        val state = _uiState.value
        _uiState.value = state.copy(ffaOnlineBusy = true, ffaOnlineStatus = null)
        viewModelScope.launch {
            val result = repo.joinRoomById(
                roomId = roomId,
                displayName = state.profile.displayName,
                peerId = state.profile.publicKeyHex
            )
            result.onSuccess { room ->
                attachOnlineFfaRoom(room)
                _uiState.value = _uiState.value.copy(
                    ffaOnlineRoom = room,
                    ffaOnlineBusy = false,
                    ffaOnlineStatus = null
                )
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    ffaOnlineBusy = false,
                    ffaOnlineStatus = err.localizedMessage ?: "Could not join room."
                )
            }
        }
    }

    fun leaveOnlineFreeForAllRoom() {
        val room = _uiState.value.ffaOnlineRoom
        detachOnlineFfaListeners()
        synchronized(ffaStateLock) {
            _uiState.value = _uiState.value.copy(
                ffaOnlineRoom = null,
                ffaOnlineBusy = false,
                ffaOnlineStatus = null,
                freeForAllSession = null,
                freeForAllDrafts = emptyList(),
                freeForAllBlankExchanges = emptyList(),
                freeForAllPreview = null,
                freeForAllBusy = false,
                freeForAllPaused = false
            )
        }
        val repo = firestoreRepo
        if (room != null && repo != null && room.status == RoomStatus.WAITING) {
            viewModelScope.launch {
                repo.leaveWaitingRoom(room.id)
            }
        }
    }

    fun startOnlineFreeForAllMatch() {
        val repo = firestoreRepo ?: return
        val room = _uiState.value.ffaOnlineRoom ?: return
        if (room.hostUid != authenticatedUid) return
        if (room.members.size < 2) {
            _uiState.value = _uiState.value.copy(ffaOnlineStatus = "Wait for at least 1 other player to join.")
            return
        }
        if (_uiState.value.ffaOnlineBusy) return
        val isGrowing = room.rulesetName.contains("Growing", ignoreCase = true)
        val sizeOverride = if (isGrowing) null else room.boardWidth.coerceIn(7, 21)
        val baseRuleset = _uiState.value.activeRuleset
        val humanPlayers = room.members.map { it.uid to it.displayName }

        _uiState.value = _uiState.value.copy(ffaOnlineBusy = true, ffaOnlineStatus = null)
        viewModelScope.launch(Dispatchers.Default) {
            val session = freeForAllCoordinator.startMultiplayerSession(
                baseRuleset = baseRuleset,
                humanPlayers = humanPlayers,
                growingBoard = isGrowing,
                boardSizeOverride = sizeOverride
            )
            val taggedRuleset = session.ruleset.copy(name = room.rulesetName)
            val taggedSession = session.copy(ruleset = taggedRuleset)
            val scoresSummary = FreeForAllSessionCodec.buildScoresSummary(taggedSession)
            val snapshotJson = FreeForAllSessionCodec.encode(taggedSession)

            // Must transition room to IN_PROGRESS before creating snapshot (per firestore.rules)
            val startRes = repo.startRoomMatch(
                roomId = room.id,
                matchId = taggedSession.sessionId,
                ruleset = taggedRuleset,
                activeTurnUid = "",
                activeTurnName = "Free-for-All",
                scoresSummary = scoresSummary
            )
            if (startRes.isFailure) {
                _uiState.value = _uiState.value.copy(
                    ffaOnlineBusy = false,
                    ffaOnlineStatus = startRes.exceptionOrNull()?.localizedMessage ?: "Failed to start match."
                )
                return@launch
            }
            val snapRes = repo.saveRoomSnapshot(
                roomId = room.id,
                memberUids = room.memberUids,
                matchId = taggedSession.sessionId,
                turnNumber = taggedSession.boardVersion,
                activeTurnUid = "",
                activeTurnName = "Free-for-All",
                status = RoomStatus.IN_PROGRESS,
                scoresSummary = scoresSummary,
                snapshotJson = snapshotJson
            )
            if (snapRes.isFailure) {
                _uiState.value = _uiState.value.copy(
                    ffaOnlineBusy = false,
                    ffaOnlineStatus = snapRes.exceptionOrNull()?.localizedMessage ?: "Failed to publish match board."
                )
                return@launch
            }
            synchronized(ffaStateLock) {
                ffaSavedFinishedSessionId = null
                _uiState.value = _uiState.value.copy(
                    freeForAllSession = taggedSession,
                    freeForAllDrafts = emptyList(),
                    freeForAllBlankExchanges = emptyList(),
                    freeForAllPreview = null,
                    freeForAllPaused = false,
                    ffaOnlineBusy = false,
                    ffaOnlineStatus = null
                )
            }
            attachOnlineFfaSnapshot(room.id)
        }
    }

    fun rematchOnlineFreeForAll() {
        val repo = firestoreRepo ?: return
        val room = _uiState.value.ffaOnlineRoom ?: return
        if (room.hostUid != authenticatedUid || room.members.size < 2) return
        if (_uiState.value.ffaOnlineBusy) return
        val isGrowing = room.rulesetName.contains("Growing", ignoreCase = true)
        val sizeOverride = if (isGrowing) null else room.boardWidth.coerceIn(7, 21)
        val baseRuleset = _uiState.value.activeRuleset
        val humanPlayers = room.members.map { it.uid to it.displayName }

        _uiState.value = _uiState.value.copy(ffaOnlineBusy = true, ffaOnlineStatus = null)
        viewModelScope.launch(Dispatchers.Default) {
            val session = freeForAllCoordinator.startMultiplayerSession(
                baseRuleset = baseRuleset,
                humanPlayers = humanPlayers,
                growingBoard = isGrowing,
                boardSizeOverride = sizeOverride
            )
            val taggedSession = session.copy(ruleset = session.ruleset.copy(name = room.rulesetName))
            val scoresSummary = FreeForAllSessionCodec.buildScoresSummary(taggedSession)
            val snapshotJson = FreeForAllSessionCodec.encode(taggedSession)

            val rematchRes = repo.rematchRoom(
                roomId = room.id,
                memberUids = room.memberUids,
                newMatchId = taggedSession.sessionId,
                activeTurnUid = "",
                activeTurnName = "Free-for-All",
                scoresSummary = scoresSummary,
                nextRematchCount = room.rematchCount + 1,
                snapshotStatus = RoomStatus.IN_PROGRESS,
                snapshotJson = snapshotJson
            )
            if (rematchRes.isFailure) {
                _uiState.value = _uiState.value.copy(
                    ffaOnlineBusy = false,
                    ffaOnlineStatus = rematchRes.exceptionOrNull()?.localizedMessage ?: "Failed to start rematch."
                )
                return@launch
            }
            synchronized(ffaStateLock) {
                ffaSavedFinishedSessionId = null
                _uiState.value = _uiState.value.copy(
                    freeForAllSession = taggedSession,
                    freeForAllDrafts = emptyList(),
                    freeForAllBlankExchanges = emptyList(),
                    freeForAllPreview = null,
                    freeForAllPaused = false,
                    ffaOnlineBusy = false,
                    ffaOnlineStatus = null
                )
            }
        }
    }

    private fun detachOnlineFfaListeners() {
        ffaRoomDocJob?.cancel()
        ffaRoomDocJob = null
        ffaSnapshotJob?.cancel()
        ffaSnapshotJob = null
    }

    private fun attachOnlineFfaRoom(initialRoom: MultiplayerRoomDoc) {
        val repo = firestoreRepo ?: return
        detachOnlineFfaListeners()
        ffaRoomDocJob = viewModelScope.launch {
            repo.observeRoom(initialRoom.id).collect { updated ->
                if (updated == null) {
                    detachOnlineFfaListeners()
                    _uiState.value = _uiState.value.copy(
                        ffaOnlineRoom = null,
                        freeForAllSession = null,
                        freeForAllDrafts = emptyList(),
                        freeForAllBlankExchanges = emptyList(),
                        freeForAllPreview = null,
                        ffaOnlineStatus = "Online room was closed by the host."
                    )
                    return@collect
                }
                _uiState.value = _uiState.value.copy(ffaOnlineRoom = updated)
                if (updated.status != RoomStatus.WAITING && ffaSnapshotJob?.isActive != true) {
                    attachOnlineFfaSnapshot(updated.id)
                }
            }
        }
        if (initialRoom.status != RoomStatus.WAITING) {
            attachOnlineFfaSnapshot(initialRoom.id)
        }
    }

    private fun attachOnlineFfaSnapshot(roomId: String) {
        val repo = firestoreRepo ?: return
        if (ffaSnapshotJob?.isActive == true) return
        ffaSnapshotJob = viewModelScope.launch(Dispatchers.Default) {
            // Brief retry wait in case the host just set room status=IN_PROGRESS and is still writing the initial snapshot
            var attempts = 0
            while (attempts < 6) {
                val snap = repo.loadRoomSnapshot(roomId).getOrNull()
                if (snap != null && snap.snapshotJson.isNotBlank()) {
                    applyIncomingOnlineFfaSnapshot(snap.snapshotJson)
                    break
                }
                attempts++
                kotlinx.coroutines.delay(350L)
            }
            repo.observeRoomSnapshot(roomId).collect { doc ->
                val json = doc?.snapshotJson ?: return@collect
                if (json.isNotBlank()) {
                    applyIncomingOnlineFfaSnapshot(json)
                }
            }
        }
    }

    private fun applyIncomingOnlineFfaSnapshot(snapshotJson: String) {
        val fallbackRuleset = _uiState.value.activeRuleset
        val decoded = FreeForAllSessionCodec.decode(snapshotJson, fallbackRuleset) ?: return
        synchronized(ffaStateLock) {
            val state = _uiState.value
            val current = state.freeForAllSession
            val isNewMatch = current == null || current.sessionId != decoded.sessionId
            if (!isNewMatch && decoded.boardVersion < current.boardVersion) {
                return
            }
            val seatIdx = localFfaSeatIndex(decoded)
            val update = if (isNewMatch) {
                FreeForAllCoordinator.TickDraftUpdate(emptyList(), emptyList(), null)
            } else {
                freeForAllCoordinator.reconcileDraftsAfterRemoteUpdate(
                    prevSession = current,
                    nextSession = decoded,
                    seatIndex = seatIdx,
                    currentDrafts = state.freeForAllDrafts,
                    currentBlankExchanges = state.freeForAllBlankExchanges
                )
            }
            val nextCollisionSeq = if (update.collidedDraftCount > 0) {
                state.freeForAllCollisionSeq + 1
            } else {
                state.freeForAllCollisionSeq
            }
            val updatedHistory = if (decoded.isFinished && ffaSavedFinishedSessionId != decoded.sessionId) {
                ffaSavedFinishedSessionId = decoded.sessionId
                freeForAllCoordinator.saveFinishedSession(decoded)
            } else {
                state.matchHistory
            }
            _uiState.value = state.copy(
                freeForAllSession = decoded,
                freeForAllDrafts = update.drafts,
                freeForAllBlankExchanges = update.blankExchanges,
                freeForAllPreview = update.preview,
                freeForAllCollisionSeq = nextCollisionSeq,
                freeForAllPaused = false,
                matchHistory = updatedHistory
            )
        }
    }

    fun clearFreeForAllSession() {
        val room = _uiState.value.ffaOnlineRoom
        detachOnlineFfaListeners()
        ffaGuestTimeoutJob?.cancel()
        ffaGuestTimeoutJob = null
        ffaGuestPendingRequestId = null
        if (ffaSameRoomInitialized) {
            ffaSameRoomCoordinator.stopAll(preserveTransport = true)
        }
        synchronized(ffaStateLock) {
            _uiState.value = _uiState.value.copy(
                freeForAllSession = null,
                freeForAllDrafts = emptyList(),
                freeForAllBlankExchanges = emptyList(),
                freeForAllPreview = null,
                freeForAllBusy = false,
                freeForAllPaused = false,
                ffaOnlineRoom = null,
                ffaOnlineBusy = false,
                ffaOnlineStatus = null
            )
        }
        val repo = firestoreRepo
        if (room != null && repo != null && room.status == RoomStatus.WAITING) {
            viewModelScope.launch {
                repo.leaveWaitingRoom(room.id)
            }
        }
    }

    fun setFreeForAllPaused(paused: Boolean) {
        if (_uiState.value.ffaOnlineRoom != null || _uiState.value.ffaSameRoom.isActive) return
        _uiState.value = _uiState.value.copy(freeForAllPaused = paused)
    }

    fun placeFreeForAllDraft(coord: Coord, tile: Tile, assignedBlankSymbol: String?) {
        synchronized(ffaStateLock) {
            val session = _uiState.value.freeForAllSession ?: return
            if (session.isFinished || _uiState.value.freeForAllBusy || _uiState.value.freeForAllPaused) return
            if (session.board.tileAt(coord) != null || session.board.isBlocked(coord)) return
            val seatIdx = localFfaSeatIndex(session)
            val (nextDrafts, preview) = freeForAllCoordinator.placeDraft(
                session = session,
                currentDrafts = _uiState.value.freeForAllDrafts,
                currentBlankExchanges = _uiState.value.freeForAllBlankExchanges,
                coord = coord,
                tile = tile,
                blankSymbol = assignedBlankSymbol,
                seatIndex = seatIdx
            )
            _uiState.value = _uiState.value.copy(
                freeForAllDrafts = nextDrafts,
                freeForAllPreview = preview
            )
        }
    }

    fun removeFreeForAllDraftAt(coord: Coord) {
        synchronized(ffaStateLock) {
            val session = _uiState.value.freeForAllSession ?: return
            if (session.isFinished || _uiState.value.freeForAllBusy) return
            val seatIdx = localFfaSeatIndex(session)
            val (nextDrafts, preview) = freeForAllCoordinator.removeDraftAt(
                session = session,
                currentDrafts = _uiState.value.freeForAllDrafts,
                currentBlankExchanges = _uiState.value.freeForAllBlankExchanges,
                coord = coord,
                seatIndex = seatIdx
            )
            _uiState.value = _uiState.value.copy(
                freeForAllDrafts = nextDrafts,
                freeForAllPreview = preview
            )
        }
    }

    fun undoLastFreeForAllDraft(): Coord? {
        synchronized(ffaStateLock) {
            val session = _uiState.value.freeForAllSession ?: return null
            if (session.isFinished || _uiState.value.freeForAllBusy) return null
            val seatIdx = localFfaSeatIndex(session)
            val (nextDrafts, preview, removedCoord) = freeForAllCoordinator.undoLastDraft(
                session = session,
                currentDrafts = _uiState.value.freeForAllDrafts,
                currentBlankExchanges = _uiState.value.freeForAllBlankExchanges,
                seatIndex = seatIdx
            )
            _uiState.value = _uiState.value.copy(
                freeForAllDrafts = nextDrafts,
                freeForAllPreview = preview
            )
            return removedCoord
        }
    }

    fun recallFreeForAllDrafts() {
        synchronized(ffaStateLock) {
            _uiState.value = _uiState.value.copy(
                freeForAllDrafts = emptyList(),
                freeForAllBlankExchanges = emptyList(),
                freeForAllPreview = null
            )
        }
    }

    fun stealFreeForAllBlankAt(coord: Coord): Boolean {
        synchronized(ffaStateLock) {
            val session = _uiState.value.freeForAllSession ?: return false
            if (session.isFinished || _uiState.value.freeForAllBusy || _uiState.value.freeForAllPaused) return false
            if (!session.ruleset.allowStealBlank) return false
            val currentExchanges = _uiState.value.freeForAllBlankExchanges
            if (currentExchanges.any { it.boardCoord == coord }) return false
            val seatIdx = localFfaSeatIndex(session)
            val baseRack = session.rackForSeat(seatIdx)
            val (effectiveBoard, effectiveRack) = MatchEngine.applyBlankExchanges(session.board, baseRack, currentExchanges)
                ?: return false
            val placed = effectiveBoard.tileAt(coord) ?: return false
            val needed = placed.tile.assignedBlankSymbol?.takeIf { placed.tile.isBlank && it.isNotEmpty() } ?: return false
            val draftedTileIds = _uiState.value.freeForAllDrafts.map { it.tile.id }.toSet()
            val matchingTile = effectiveRack.firstOrNull {
                !it.isBlank && it.id !in draftedTileIds && it.symbol.equals(needed, ignoreCase = true)
            } ?: return false
            val nextExchanges = currentExchanges + BlankExchange(coord, matchingTile.id)
            val preview = freeForAllCoordinator.evaluatePreview(
                session,
                _uiState.value.freeForAllDrafts,
                nextExchanges,
                seatIndex = seatIdx
            )
            _uiState.value = _uiState.value.copy(
                freeForAllBlankExchanges = nextExchanges,
                freeForAllPreview = preview
            )
            if (sfxEnabled()) GameSoundEffects.playTileTap()
            return true
        }
    }

    fun submitFreeForAllPlay() {
        val state = _uiState.value
        if (state.freeForAllBusy || state.freeForAllPaused) return
        val onlineRoom = state.ffaOnlineRoom
        val repo = firestoreRepo
        if (onlineRoom != null && repo != null) {
            val session = state.freeForAllSession ?: return
            val drafts = state.freeForAllDrafts
            val exchanges = state.freeForAllBlankExchanges
            if (session.isFinished || drafts.isEmpty()) return
            val seatIdx = localFfaSeatIndex(session)
            val fallbackRuleset = state.activeRuleset
            _uiState.value = state.copy(freeForAllBusy = true)
            viewModelScope.launch(Dispatchers.Default) {
                var committedSession: com.competitivewords.core.engine.FreeForAllEngine.FreeForAllSession? = null
                val txRes = repo.applyFfaSnapshotTransaction(
                    roomId = onlineRoom.id,
                    expectedMatchId = session.sessionId
                ) { latestJson ->
                    val latest = FreeForAllSessionCodec.decode(latestJson, fallbackRuleset)
                        ?: return@applyFfaSnapshotTransaction FirestoreMultiplayerRepository.FfaTxOutcome.Rejected("Invalid match data.")
                    val latestSeat = latest.seatIndexForPlayer(authenticatedUid.ifBlank { null })
                    val ringShift = ((latest.board.width - session.board.width) / 2).coerceAtLeast(0)
                    val adjustedDrafts = if (ringShift > 0) {
                        drafts.map { it.copy(coord = Coord(it.coord.x + ringShift, it.coord.y + ringShift)) }
                    } else {
                        drafts
                    }
                    val adjustedExchanges = if (ringShift > 0) {
                        exchanges.map { it.copy(boardCoord = Coord(it.boardCoord.x + ringShift, it.boardCoord.y + ringShift)) }
                    } else {
                        exchanges
                    }
                    val next = freeForAllCoordinator.applyPlayForTransaction(
                        session = latest,
                        seatIndex = latestSeat,
                        drafts = adjustedDrafts,
                        blankExchanges = adjustedExchanges
                    )
                    if (next == null) {
                        FirestoreMultiplayerRepository.FfaTxOutcome.Conflict(latestJson)
                    } else {
                        committedSession = next
                        FirestoreMultiplayerRepository.FfaTxOutcome.Committed(
                            snapshotJson = FreeForAllSessionCodec.encode(next),
                            turnNumber = next.boardVersion,
                            scoresSummary = FreeForAllSessionCodec.buildScoresSummary(next),
                            finished = next.isFinished
                        )
                    }
                }
                txRes.onSuccess { outcome ->
                    when (outcome) {
                        is FirestoreMultiplayerRepository.FfaTxOutcome.Committed -> {
                            if (sfxEnabled()) GameSoundEffects.playWordScored(false)
                            val applied = committedSession
                            synchronized(ffaStateLock) {
                                val updatedHistory = if (applied != null && applied.isFinished && ffaSavedFinishedSessionId != applied.sessionId) {
                                    ffaSavedFinishedSessionId = applied.sessionId
                                    freeForAllCoordinator.saveFinishedSession(applied)
                                } else {
                                    _uiState.value.matchHistory
                                }
                                _uiState.value = _uiState.value.copy(
                                    freeForAllSession = applied ?: _uiState.value.freeForAllSession,
                                    freeForAllDrafts = emptyList(),
                                    freeForAllBlankExchanges = emptyList(),
                                    freeForAllPreview = null,
                                    freeForAllBusy = false,
                                    matchHistory = updatedHistory
                                )
                            }
                        }
                        is FirestoreMultiplayerRepository.FfaTxOutcome.Conflict -> {
                            _uiState.value = _uiState.value.copy(
                                freeForAllBusy = false,
                                freeForAllCollisionSeq = _uiState.value.freeForAllCollisionSeq + 1
                            )
                            applyIncomingOnlineFfaSnapshot(outcome.latestSnapshotJson)
                        }
                        is FirestoreMultiplayerRepository.FfaTxOutcome.Rejected -> {
                            _uiState.value = _uiState.value.copy(
                                freeForAllBusy = false,
                                ffaOnlineStatus = outcome.reason
                            )
                        }
                    }
                }.onFailure { err ->
                    _uiState.value = _uiState.value.copy(
                        freeForAllBusy = false,
                        ffaOnlineStatus = err.localizedMessage ?: "Failed to submit move."
                    )
                }
            }
            return
        }

        val sameRoom = state.ffaSameRoom
        if (sameRoom.isGuest()) {
            val session = state.freeForAllSession ?: return
            val drafts = state.freeForAllDrafts
            val exchanges = state.freeForAllBlankExchanges
            if (session.isFinished || drafts.isEmpty()) return
            val reqId = UUID.randomUUID().toString()
            ffaGuestPendingRequestId = reqId
            _uiState.value = state.copy(freeForAllBusy = true, ffaOnlineStatus = null)
            val sent = ffaSameRoomCoordinator.sendGuestActionRequest(
                com.competitivewords.core.protocol.PeerMessage.FfaActionRequest(
                    sessionId = session.sessionId,
                    requestId = reqId,
                    expectedBoardWidth = session.board.width,
                    actionKind = "PLAY",
                    placements = drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) },
                    blankExchanges = exchanges
                )
            )
            if (sent) {
                startFfaGuestActionTimeout(reqId)
            } else {
                ffaGuestPendingRequestId = null
                _uiState.value = _uiState.value.copy(
                    freeForAllBusy = false,
                    ffaOnlineStatus = "Not connected to same-room host."
                )
            }
            return
        }

        viewModelScope.launch(Dispatchers.Default) {
            val outcome = synchronized(ffaStateLock) {
                val session = _uiState.value.freeForAllSession ?: return@synchronized null
                val drafts = _uiState.value.freeForAllDrafts
                val exchanges = _uiState.value.freeForAllBlankExchanges
                if (session.isFinished || drafts.isEmpty()) return@synchronized null
                freeForAllCoordinator.submitHumanPlay(session, drafts, exchanges, localFfaSeatIndex(session))
            } ?: return@launch
            if (sfxEnabled()) {
                GameSoundEffects.playWordScored(false)
            }
            synchronized(ffaStateLock) {
                _uiState.value = _uiState.value.copy(
                    freeForAllSession = outcome.session,
                    freeForAllDrafts = emptyList(),
                    freeForAllBlankExchanges = emptyList(),
                    freeForAllPreview = null,
                    matchHistory = outcome.savedHistory ?: _uiState.value.matchHistory
                )
            }
            if (_uiState.value.ffaSameRoom.isActive && _uiState.value.ffaSameRoom.isHost) {
                ffaSameRoomCoordinator.broadcastSession(outcome.session)
            }
        }
    }

    fun submitFreeForAllSwap(tileIds: List<Int>) {
        val state = _uiState.value
        if (tileIds.isEmpty() || state.freeForAllBusy || state.freeForAllPaused) return
        val onlineRoom = state.ffaOnlineRoom
        val repo = firestoreRepo
        if (onlineRoom != null && repo != null) {
            val session = state.freeForAllSession ?: return
            if (session.isFinished) return
            val fallbackRuleset = state.activeRuleset
            _uiState.value = state.copy(freeForAllBusy = true)
            viewModelScope.launch(Dispatchers.Default) {
                var committedSession: com.competitivewords.core.engine.FreeForAllEngine.FreeForAllSession? = null
                val txRes = repo.applyFfaSnapshotTransaction(
                    roomId = onlineRoom.id,
                    expectedMatchId = session.sessionId
                ) { latestJson ->
                    val latest = FreeForAllSessionCodec.decode(latestJson, fallbackRuleset)
                        ?: return@applyFfaSnapshotTransaction FirestoreMultiplayerRepository.FfaTxOutcome.Rejected("Invalid match data.")
                    val latestSeat = latest.seatIndexForPlayer(authenticatedUid.ifBlank { null })
                    val next = freeForAllCoordinator.applySwapForTransaction(latest, latestSeat, tileIds)
                    if (next == null) {
                        FirestoreMultiplayerRepository.FfaTxOutcome.Conflict(latestJson)
                    } else {
                        committedSession = next
                        FirestoreMultiplayerRepository.FfaTxOutcome.Committed(
                            snapshotJson = FreeForAllSessionCodec.encode(next),
                            turnNumber = next.boardVersion,
                            scoresSummary = FreeForAllSessionCodec.buildScoresSummary(next),
                            finished = next.isFinished
                        )
                    }
                }
                txRes.onSuccess { outcome ->
                    when (outcome) {
                        is FirestoreMultiplayerRepository.FfaTxOutcome.Committed -> {
                            synchronized(ffaStateLock) {
                                _uiState.value = _uiState.value.copy(
                                    freeForAllSession = committedSession ?: _uiState.value.freeForAllSession,
                                    freeForAllDrafts = emptyList(),
                                    freeForAllBlankExchanges = emptyList(),
                                    freeForAllPreview = null,
                                    freeForAllBusy = false
                                )
                            }
                        }
                        is FirestoreMultiplayerRepository.FfaTxOutcome.Conflict -> {
                            _uiState.value = _uiState.value.copy(freeForAllBusy = false)
                            applyIncomingOnlineFfaSnapshot(outcome.latestSnapshotJson)
                        }
                        is FirestoreMultiplayerRepository.FfaTxOutcome.Rejected -> {
                            _uiState.value = _uiState.value.copy(
                                freeForAllBusy = false,
                                ffaOnlineStatus = outcome.reason
                            )
                        }
                    }
                }.onFailure { err ->
                    _uiState.value = _uiState.value.copy(
                        freeForAllBusy = false,
                        ffaOnlineStatus = err.localizedMessage ?: "Failed to swap tiles."
                    )
                }
            }
            return
        }

        val sameRoom = state.ffaSameRoom
        if (sameRoom.isGuest()) {
            val session = state.freeForAllSession ?: return
            if (session.isFinished) return
            val reqId = UUID.randomUUID().toString()
            ffaGuestPendingRequestId = reqId
            _uiState.value = state.copy(freeForAllBusy = true, ffaOnlineStatus = null)
            val sent = ffaSameRoomCoordinator.sendGuestActionRequest(
                com.competitivewords.core.protocol.PeerMessage.FfaActionRequest(
                    sessionId = session.sessionId,
                    requestId = reqId,
                    expectedBoardWidth = session.board.width,
                    actionKind = "SWAP",
                    swapTileIds = tileIds
                )
            )
            if (sent) {
                startFfaGuestActionTimeout(reqId)
            } else {
                ffaGuestPendingRequestId = null
                _uiState.value = _uiState.value.copy(
                    freeForAllBusy = false,
                    ffaOnlineStatus = "Not connected to same-room host."
                )
            }
            return
        }

        viewModelScope.launch(Dispatchers.Default) {
            val outcome = synchronized(ffaStateLock) {
                val session = _uiState.value.freeForAllSession ?: return@synchronized null
                if (session.isFinished) return@synchronized null
                freeForAllCoordinator.submitHumanSwap(session, tileIds, localFfaSeatIndex(session))
            } ?: return@launch
            synchronized(ffaStateLock) {
                _uiState.value = _uiState.value.copy(
                    freeForAllSession = outcome.session,
                    freeForAllDrafts = emptyList(),
                    freeForAllBlankExchanges = emptyList(),
                    freeForAllPreview = null
                )
            }
            if (_uiState.value.ffaSameRoom.isActive && _uiState.value.ffaSameRoom.isHost) {
                ffaSameRoomCoordinator.broadcastSession(outcome.session)
            }
        }
    }

    fun tickFreeForAll(deltaMs: Long) {
        if (_uiState.value.freeForAllBusy || _uiState.value.freeForAllPaused) return
        if (_uiState.value.ffaOnlineRoom != null || _uiState.value.ffaSameRoom.isActive) return
        if (!ffaTickRunning.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.Default) {
            try {
                synchronized(ffaStateLock) {
                    val state = _uiState.value
                    val session = state.freeForAllSession ?: return@synchronized
                    if (session.isFinished || state.freeForAllPaused || session.botCount() == 0) return@synchronized
                    val (outcome, update) = freeForAllCoordinator.tickRealTime(
                        session = session,
                        deltaMs = deltaMs,
                        currentDrafts = state.freeForAllDrafts,
                        currentBlankExchanges = state.freeForAllBlankExchanges
                    )
                    val nextCollisionSeq = if (update.collidedDraftCount > 0) {
                        state.freeForAllCollisionSeq + 1
                    } else {
                        state.freeForAllCollisionSeq
                    }
                    _uiState.value = state.copy(
                        freeForAllSession = outcome.session,
                        freeForAllDrafts = update.drafts,
                        freeForAllBlankExchanges = update.blankExchanges,
                        freeForAllPreview = update.preview,
                        freeForAllCollisionSeq = nextCollisionSeq,
                        matchHistory = outcome.savedHistory ?: state.matchHistory
                    )
                }
            } finally {
                ffaTickRunning.set(false)
            }
        }
    }

    fun finishFreeForAllSession() {
        val state = _uiState.value
        val onlineRoom = state.ffaOnlineRoom
        val repo = firestoreRepo
        if (onlineRoom != null && repo != null) {
            val session = state.freeForAllSession ?: return
            if (session.isFinished) return
            val fallbackRuleset = state.activeRuleset
            val actorName = state.profile.displayName.ifBlank { "Player" }
            _uiState.value = state.copy(freeForAllBusy = true)
            viewModelScope.launch(Dispatchers.Default) {
                var finishedSession: com.competitivewords.core.engine.FreeForAllEngine.FreeForAllSession? = null
                val txRes = repo.applyFfaSnapshotTransaction(
                    roomId = onlineRoom.id,
                    expectedMatchId = session.sessionId
                ) { latestJson ->
                    val latest = FreeForAllSessionCodec.decode(latestJson, fallbackRuleset)
                        ?: return@applyFfaSnapshotTransaction FirestoreMultiplayerRepository.FfaTxOutcome.Rejected("Invalid match data.")
                    val ended = com.competitivewords.core.engine.FreeForAllEngine.finishSession(
                        latest,
                        "Match ended by $actorName"
                    )
                    finishedSession = ended
                    FirestoreMultiplayerRepository.FfaTxOutcome.Committed(
                        snapshotJson = FreeForAllSessionCodec.encode(ended),
                        turnNumber = ended.boardVersion,
                        scoresSummary = FreeForAllSessionCodec.buildScoresSummary(ended),
                        finished = true
                    )
                }
                txRes.onSuccess {
                    val ended = finishedSession
                    synchronized(ffaStateLock) {
                        val updatedHistory = if (ended != null && ffaSavedFinishedSessionId != ended.sessionId) {
                            ffaSavedFinishedSessionId = ended.sessionId
                            freeForAllCoordinator.saveFinishedSession(ended)
                        } else {
                            _uiState.value.matchHistory
                        }
                        _uiState.value = _uiState.value.copy(
                            freeForAllSession = ended ?: _uiState.value.freeForAllSession,
                            freeForAllDrafts = emptyList(),
                            freeForAllBlankExchanges = emptyList(),
                            freeForAllPreview = null,
                            freeForAllBusy = false,
                            freeForAllPaused = false,
                            matchHistory = updatedHistory
                        )
                    }
                }.onFailure { err ->
                    _uiState.value = _uiState.value.copy(
                        freeForAllBusy = false,
                        ffaOnlineStatus = err.localizedMessage ?: "Failed to finish match."
                    )
                }
            }
            return
        }

        val sameRoom = state.ffaSameRoom
        if (sameRoom.isGuest()) {
            val session = state.freeForAllSession ?: return
            if (session.isFinished) return
            val reqId = UUID.randomUUID().toString()
            ffaGuestPendingRequestId = reqId
            _uiState.value = state.copy(freeForAllBusy = true, ffaOnlineStatus = null)
            val sent = ffaSameRoomCoordinator.sendGuestActionRequest(
                com.competitivewords.core.protocol.PeerMessage.FfaActionRequest(
                    sessionId = session.sessionId,
                    requestId = reqId,
                    expectedBoardWidth = session.board.width,
                    actionKind = "FINISH"
                )
            )
            if (sent) {
                startFfaGuestActionTimeout(reqId)
            } else {
                ffaGuestPendingRequestId = null
                _uiState.value = _uiState.value.copy(freeForAllBusy = false)
            }
            return
        }

        viewModelScope.launch(Dispatchers.Default) {
            var finishedToBroadcast: com.competitivewords.core.engine.FreeForAllEngine.FreeForAllSession? = null
            synchronized(ffaStateLock) {
                val session = _uiState.value.freeForAllSession ?: return@synchronized
                if (session.isFinished) return@synchronized
                val outcome = freeForAllCoordinator.finishSession(session)
                finishedToBroadcast = outcome.session
                _uiState.value = _uiState.value.copy(
                    freeForAllSession = outcome.session,
                    freeForAllDrafts = emptyList(),
                    freeForAllBlankExchanges = emptyList(),
                    freeForAllPreview = null,
                    freeForAllPaused = false,
                    matchHistory = outcome.savedHistory ?: _uiState.value.matchHistory
                )
            }
            val ended = finishedToBroadcast
            if (ended != null && _uiState.value.ffaSameRoom.isActive && _uiState.value.ffaSameRoom.isHost) {
                ffaSameRoomCoordinator.broadcastSession(ended)
            }
        }
    }

    fun buildFreeForAllReplayEntry(): MatchHistoryEntry? {
        val session = _uiState.value.freeForAllSession ?: return null
        return freeForAllCoordinator.buildHistoryEntry(session)
    }

    // ---- Item Mode (Unlockable Single-Use Tactical Items + Hyper Blitz Frenzy + Full Multiplayer) ----

    fun resolveItemModeViewingSeat(
        session: com.competitivewords.core.engine.ItemModeEngine.ItemModeSession,
        state: AppUiState = _uiState.value
    ): Int {
        if (state.itemModeConnectionMode == ConnectionMode.PASS_AND_PLAY) {
            if (session.activeSeat().kind == PlayerKind.HUMAN) {
                return session.activeSeatIndex
            }
            return session.humanSeatIndex()
        }
        session.activeSeatIndex.takeIf { it in seatsSharingThisPhone(session.seats, state) }?.let { return it }
        return resolveItemModeOwnSeat(session, state)
    }

    /** This device's own seat in a multi-device match, whoever's turn it is. */
    private fun resolveItemModeOwnSeat(
        session: com.competitivewords.core.engine.ItemModeEngine.ItemModeSession,
        state: AppUiState
    ): Int {
        state.itemModeLocalSeatIndex?.takeIf { idx -> session.seats.any { it.seatIndex == idx } }?.let { return it }
        session.seats.firstOrNull {
            it.kind == PlayerKind.HUMAN && matchesLocalPlayerId(it.playerId, state.profile.publicKeyHex)
        }?.let { return it.seatIndex }
        return session.humanSeatIndex()
    }

    /**
     * The seat whose result this device's progress records. In pass-and-play every seat is local and
     * the first human keeps the record; otherwise it is this device's own seat, never the last actor.
     */
    fun resolveItemModeProgressSeat(
        session: com.competitivewords.core.engine.ItemModeEngine.ItemModeSession,
        state: AppUiState = _uiState.value
    ): Int {
        if (state.itemModeConnectionMode == ConnectionMode.PASS_AND_PLAY) return session.humanSeatIndex()
        return resolveItemModeOwnSeat(session, state)
    }

    fun isLocalItemModePlayersTurn(
        session: com.competitivewords.core.engine.ItemModeEngine.ItemModeSession,
        state: AppUiState = _uiState.value
    ): Boolean {
        if (session.isFinished) return false
        if (session.isFrenzyActive) return true
        val active = session.activeSeat()
        if (active.kind != PlayerKind.HUMAN) return false
        return when (state.itemModeConnectionMode) {
            ConnectionMode.PASS_AND_PLAY -> true
            ConnectionMode.LOCAL_WEB_HOST -> !active.playerId.startsWith("web-")
            else -> active.seatIndex == resolveItemModeViewingSeat(session, state)
        }
    }

    fun startItemModeSession(
        botCount: Int = 1,
        aiTier: Int = _uiState.value.quickPlaySettings.aiTier,
        boardSize: Int = 11
    ) {
        leaveLiveLobbyForOwnGame()
        itemAiJob?.cancel()
        itemAiJob = null
        _uiState.value = _uiState.value.copy(
            itemModeBusy = true,
            itemModeDrafts = emptyList(),
            itemModeBlankExchanges = emptyList(),
            itemModePreview = null,
            itemModeHandoffSeatName = null,
            itemModeActiveFirebaseRoom = null
        )
        viewModelScope.launch(Dispatchers.Default) {
            val state = _uiState.value
            val outcome = itemModeCoordinator.startSession(
                baseRuleset = state.activeRuleset.copy(shiftyIntervalTurns = 0),
                humanName = state.profile.displayName,
                botCount = botCount,
                aiTier = aiTier,
                boardSize = boardSize,
                progress = state.itemModeProgress
            )
            synchronized(itemStateLock) {
                _uiState.value = _uiState.value.copy(
                    itemModeSession = outcome.session,
                    itemModeConnectionMode = ConnectionMode.PASS_AND_PLAY,
                    itemModeLocalSeatIndex = 0,
                    itemModeHandoffSeatName = null,
                    itemModeActiveFirebaseRoom = null,
                    itemModeDrafts = emptyList(),
                    itemModeBlankExchanges = emptyList(),
                    itemModePreview = null,
                    itemModeBusy = false,
                    itemModePendingItemSplash = null
                )
            }
        }
    }

    fun startLobbyItemModeMatch() {
        val state = _uiState.value
        val mode = state.connectionMode
        val seats = state.lobbySeats.takeIf { it.size in 2..4 } ?: defaultLobbySeats(state.profile)
        if (mode != ConnectionMode.PASS_AND_PLAY && seats.count { it.kind == PlayerKind.HUMAN } < 2) {
            val isSameRoom = mode == ConnectionMode.LAN_WIFI ||
                mode == ConnectionMode.LOCAL_WEB_HOST ||
                mode == ConnectionMode.NEARBY_OFFLINE ||
                mode == ConnectionMode.USB_DIRECT ||
                mode == ConnectionMode.UHF_RADIO
            postStatus(
                res().getString(
                    if (isSameRoom) R.string.lobby_same_room_min_humans_warning
                    else R.string.lobby_remote_min_humans_warning
                )
            )
            return
        }
        itemAiJob?.cancel()
        itemAiJob = null
        val creatorSeat = seats.firstOrNull {
            it.kind == PlayerKind.HUMAN && matchesLocalPlayerId(it.playerId, state.profile.publicKeyHex)
        }?.seatIndex ?: seats.firstOrNull { it.kind == PlayerKind.HUMAN }?.seatIndex ?: 0

        _uiState.value = state.copy(
            itemModeBusy = true,
            itemModeDrafts = emptyList(),
            itemModeBlankExchanges = emptyList(),
            itemModePreview = null,
            itemModeHandoffSeatName = null,
            itemModeActiveFirebaseRoom = null
        )
        viewModelScope.launch(Dispatchers.Default) {
            val latest = _uiState.value
            val outcome = itemModeCoordinator.startMultiplayerSession(
                baseRuleset = buildLobbyItemRuleset(latest),
                seats = seats,
                progress = latest.itemModeProgress
            )
            synchronized(itemStateLock) {
                _uiState.value = _uiState.value.copy(
                    itemModeSession = outcome.session,
                    itemModeConnectionMode = mode,
                    itemModeLocalSeatIndex = creatorSeat,
                    itemModeHandoffSeatName = null,
                    itemModeActiveFirebaseRoom = null,
                    itemModeDrafts = emptyList(),
                    itemModeBlankExchanges = emptyList(),
                    itemModePreview = null,
                    itemModeBusy = false,
                    itemModePendingItemSplash = null
                )
            }
            if (mode == ConnectionMode.LOCAL_WEB_HOST) {
                bumpWebStateVersion()
            }
            broadcastLiveItemModeSync()
            schedulePendingItemModeAiTurnsIfNeeded()
        }
    }

    /** Starts the finished Item Mode game again; over a live link, with the players who are still here. */
    fun rematchLobbyItemMode() {
        val state = _uiState.value
        val finished = state.itemModeSession?.takeIf { it.isFinished } ?: return
        if (state.itemModeConnectionMode.isLiveLink) {
            _uiState.value = state.copy(connectionMode = state.itemModeConnectionMode)
            seatLiveLobby(finished.seats)
        }
        startLobbyItemModeMatch()
    }

    /** Who to hand the phone to before showing the next rack, when players of a multi-device match share it. */
    private fun itemModeSharedPhoneHandoffName(
        state: AppUiState,
        next: com.competitivewords.core.engine.ItemModeEngine.ItemModeSession
    ): String? {
        if (next.isFinished || next.isFrenzyActive) return null
        if (next.activeSeatIndex !in seatsSharingThisPhone(next.seats, state)) return null
        val sameTurn = state.itemModeSession?.sessionId == next.sessionId &&
            state.itemModeSession.activeSeatIndex == next.activeSeatIndex
        return if (sameTurn) state.itemModeHandoffSeatName else next.activeSeat().displayName
    }

    fun dismissItemModeHandoff() {
        synchronized(itemStateLock) {
            _uiState.value = _uiState.value.copy(itemModeHandoffSeatName = null)
        }
    }

    fun exitItemModeSession() {
        itemAiJob?.cancel()
        itemAiJob = null
        synchronized(itemStateLock) {
            _uiState.value = _uiState.value.copy(
                itemModeSession = null,
                itemModeDrafts = emptyList(),
                itemModeBlankExchanges = emptyList(),
                itemModePreview = null,
                itemModeBusy = false,
                itemModePendingItemSplash = null,
                itemModeHandoffSeatName = null,
                itemModeLocalSeatIndex = null,
                itemModeActiveFirebaseRoom = null
            )
        }
        bumpWebStateVersion()
    }

    fun placeItemModeDraftTile(coord: Coord, tileId: Int, assignedBlankSymbol: String? = null) {
        synchronized(itemStateLock) {
            val state = _uiState.value
            val session = state.itemModeSession ?: return
            if (session.isFinished || state.itemModeBusy) return
            if (!isLocalItemModePlayersTurn(session, state)) return
            val humanSeat = resolveItemModeViewingSeat(session, state)
            if (coord.x !in 0 until session.board.width || coord.y !in 0 until session.board.height) return
            if (session.board.isBlocked(coord)) return
            val isOccupied = session.board.tileAt(coord) != null
            if (isOccupied) {
                val stackArmed = session.overwriteArmedSeat == humanSeat
                val alreadyHasStackedDraft = state.itemModeDrafts.any {
                    it.coord != coord && session.board.tileAt(it.coord) != null
                }
                if (!stackArmed || alreadyHasStackedDraft || coord in session.stackedCoords || coord in session.cagedCoords) return
            }
            val baseRack = session.racks[humanSeat].orEmpty()
            val effectiveRack = if (state.itemModeBlankExchanges.isNotEmpty()) {
                MatchEngine.applyBlankExchanges(session.board, baseRack, state.itemModeBlankExchanges)?.second ?: baseRack
            } else {
                baseRack
            }
            val tile = effectiveRack.firstOrNull { it.id == tileId } ?: return
            val (nextDrafts, preview) = itemModeCoordinator.placeDraft(
                session = session,
                currentDrafts = state.itemModeDrafts,
                currentBlankExchanges = state.itemModeBlankExchanges,
                coord = coord,
                tile = tile,
                blankSymbol = assignedBlankSymbol,
                seatIndex = humanSeat
            )
            _uiState.value = state.copy(
                itemModeDrafts = nextDrafts,
                itemModePreview = preview
            )
            if (sfxEnabled()) GameSoundEffects.playTileTap()
        }
    }

    fun removeItemModeDraftTile(coord: Coord) {
        synchronized(itemStateLock) {
            val state = _uiState.value
            val session = state.itemModeSession ?: return
            if (session.isFinished || state.itemModeBusy) return
            val humanSeat = resolveItemModeViewingSeat(session, state)
            val (nextDrafts, preview) = itemModeCoordinator.removeDraftAt(
                session = session,
                currentDrafts = state.itemModeDrafts,
                currentBlankExchanges = state.itemModeBlankExchanges,
                coord = coord,
                seatIndex = humanSeat
            )
            _uiState.value = state.copy(
                itemModeDrafts = nextDrafts,
                itemModePreview = preview
            )
        }
    }

    fun clearItemModeDrafts() {
        synchronized(itemStateLock) {
            _uiState.value = _uiState.value.copy(
                itemModeDrafts = emptyList(),
                itemModeBlankExchanges = emptyList(),
                itemModePreview = null
            )
        }
    }

    fun stealItemModeBlankAt(coord: Coord): Boolean {
        synchronized(itemStateLock) {
            val state = _uiState.value
            val session = state.itemModeSession ?: return false
            if (session.isFinished || state.itemModeBusy) return false
            if (!isLocalItemModePlayersTurn(session, state)) return false
            val humanSeat = resolveItemModeViewingSeat(session, state)
            if (!session.ruleset.allowStealBlank) return false
            if (coord in session.cagedCoords) return false
            val currentExchanges = state.itemModeBlankExchanges
            if (currentExchanges.any { it.boardCoord == coord }) return false
            val baseRack = session.racks[humanSeat].orEmpty()
            val (effectiveBoard, effectiveRack) = MatchEngine.applyBlankExchanges(session.board, baseRack, currentExchanges)
                ?: return false
            val placed = effectiveBoard.tileAt(coord) ?: return false
            val needed = placed.tile.assignedBlankSymbol?.takeIf { placed.tile.isBlank && it.isNotEmpty() } ?: return false
            val draftedTileIds = state.itemModeDrafts.map { it.tile.id }.toSet()
            val matchingTile = effectiveRack.firstOrNull {
                !it.isBlank && it.id !in draftedTileIds && it.symbol.equals(needed, ignoreCase = true)
            } ?: return false
            val nextExchanges = currentExchanges + BlankExchange(coord, matchingTile.id)
            val preview = itemModeCoordinator.evaluatePreview(session, state.itemModeDrafts, nextExchanges, seatIndex = humanSeat)
            _uiState.value = state.copy(
                itemModeBlankExchanges = nextExchanges,
                itemModePreview = preview
            )
            if (sfxEnabled()) GameSoundEffects.playTileTap()
            return true
        }
    }

    fun submitItemModePlay() {
        if (_uiState.value.itemModeBusy) return
        viewModelScope.launch(Dispatchers.Default) {
            var prevActiveSeat = -1
            val outcome = synchronized(itemStateLock) {
                val state = _uiState.value
                val session = state.itemModeSession ?: return@synchronized null
                if (session.isFinished || state.itemModeDrafts.isEmpty()) return@synchronized null
                if (!isLocalItemModePlayersTurn(session, state)) return@synchronized null
                val humanSeat = resolveItemModeViewingSeat(session, state)
                prevActiveSeat = session.activeSeatIndex
                itemModeCoordinator.submitHumanPlay(
                    session = session,
                    drafts = state.itemModeDrafts,
                    blankExchanges = state.itemModeBlankExchanges,
                    currentProgress = state.itemModeProgress,
                    localPlayerId = state.profile.publicKeyHex,
                    seatIndex = humanSeat,
                    progressSeat = resolveItemModeProgressSeat(session, state)
                )
            } ?: return@launch
            applyItemModeOutcome(outcome, clearDrafts = true, playChime = true, prevActiveSeat = prevActiveSeat)
            schedulePendingItemModeAiTurnsIfNeeded()
        }
    }

    fun submitItemModeSwap(tileIds: List<Int>) {
        if (_uiState.value.itemModeBusy || tileIds.isEmpty()) return
        viewModelScope.launch(Dispatchers.Default) {
            var prevActiveSeat = -1
            val outcome = synchronized(itemStateLock) {
                val state = _uiState.value
                val session = state.itemModeSession ?: return@synchronized null
                if (session.isFinished || !isLocalItemModePlayersTurn(session, state)) return@synchronized null
                val humanSeat = resolveItemModeViewingSeat(session, state)
                prevActiveSeat = session.activeSeatIndex
                itemModeCoordinator.submitHumanSwap(session, tileIds, seatIndex = humanSeat)
            } ?: return@launch
            applyItemModeOutcome(outcome, clearDrafts = true, prevActiveSeat = prevActiveSeat)
            schedulePendingItemModeAiTurnsIfNeeded()
        }
    }

    fun freeExchangeBannedTilesItemMode() {
        if (_uiState.value.itemModeBusy) return
        viewModelScope.launch(Dispatchers.Default) {
            val outcome = synchronized(itemStateLock) {
                val state = _uiState.value
                val session = state.itemModeSession ?: return@synchronized null
                if (session.isFinished || !isLocalItemModePlayersTurn(session, state)) return@synchronized null
                val humanSeat = resolveItemModeViewingSeat(session, state)
                itemModeCoordinator.freeExchangeBannedTiles(session, seatIndex = humanSeat)
            } ?: return@launch
            applyItemModeOutcome(outcome, clearDrafts = true)
        }
    }

    fun passItemModeTurn() {
        if (_uiState.value.itemModeBusy) return
        viewModelScope.launch(Dispatchers.Default) {
            var prevActiveSeat = -1
            val outcome = synchronized(itemStateLock) {
                val state = _uiState.value
                val session = state.itemModeSession ?: return@synchronized null
                if (session.isFinished || !isLocalItemModePlayersTurn(session, state)) return@synchronized null
                val humanSeat = resolveItemModeViewingSeat(session, state)
                prevActiveSeat = session.activeSeatIndex
                itemModeCoordinator.applyPass(
                    session = session,
                    currentProgress = state.itemModeProgress,
                    localPlayerId = state.profile.publicKeyHex,
                    seatIndex = humanSeat,
                    progressSeat = resolveItemModeProgressSeat(session, state)
                )
            } ?: return@launch
            applyItemModeOutcome(outcome, clearDrafts = true, prevActiveSeat = prevActiveSeat)
            schedulePendingItemModeAiTurnsIfNeeded()
        }
    }

    fun useItemModeItem(
        instanceId: Int,
        target: com.competitivewords.core.engine.ItemModeEngine.ItemTarget =
            com.competitivewords.core.engine.ItemModeEngine.ItemTarget.None
    ) {
        if (_uiState.value.itemModeBusy) return
        viewModelScope.launch(Dispatchers.Default) {
            val outcome = synchronized(itemStateLock) {
                val state = _uiState.value
                val session = state.itemModeSession ?: return@synchronized null
                if (session.isFinished || !isLocalItemModePlayersTurn(session, state)) return@synchronized null
                val humanSeat = resolveItemModeViewingSeat(session, state)
                itemModeCoordinator.useItem(
                    session = session,
                    instanceId = instanceId,
                    target = target,
                    currentProgress = state.itemModeProgress,
                    localPlayerId = state.profile.publicKeyHex,
                    seatIndex = humanSeat,
                    progressSeat = resolveItemModeProgressSeat(session, state)
                )
            } ?: return@launch
            // Clear drafts safely on item activation (board geometry or rack may have changed)
            applyItemModeOutcome(outcome, clearDrafts = true, playChime = true)
        }
    }

    fun tickItemModeFrenzy(deltaMs: Long) {
        if (_uiState.value.itemModeBusy) return
        if (!itemFrenzyTickRunning.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.Default) {
            var shouldTriggerAi = false
            try {
                synchronized(itemStateLock) {
                    val state = _uiState.value
                    val session = state.itemModeSession ?: return@synchronized
                    if (!session.isFrenzyActive) return@synchronized
                    val (outcome, update) = itemModeCoordinator.tickFrenzy(
                        session = session,
                        deltaMs = deltaMs,
                        currentDrafts = state.itemModeDrafts,
                        currentBlankExchanges = state.itemModeBlankExchanges,
                        currentProgress = state.itemModeProgress,
                        localPlayerId = state.profile.publicKeyHex,
                        viewingSeat = resolveItemModeViewingSeat(session, state),
                        progressSeat = resolveItemModeProgressSeat(session, state)
                    )
                    val mergedUnlocked = if (outcome.newlyUnlocked.isNotEmpty()) {
                        (state.itemModeNewlyUnlocked + outcome.newlyUnlocked).distinct()
                    } else {
                        state.itemModeNewlyUnlocked
                    }
                    _uiState.value = state.copy(
                        itemModeSession = outcome.session,
                        itemModeDrafts = update.drafts,
                        itemModeBlankExchanges = update.blankExchanges,
                        itemModePreview = update.preview,
                        itemModeProgress = outcome.updatedProgress ?: state.itemModeProgress,
                        itemModeNewlyUnlocked = mergedUnlocked,
                        achievements = outcome.updatedAchievements ?: state.achievements,
                        matchHistory = outcome.savedHistory ?: state.matchHistory
                    )
                    if (update.frenzyJustEnded && !outcome.session.isFinished &&
                        outcome.session.activeSeat().kind == PlayerKind.AI
                    ) {
                        shouldTriggerAi = true
                    }
                }
            } finally {
                itemFrenzyTickRunning.set(false)
            }
            if (shouldTriggerAi) {
                schedulePendingItemModeAiTurnsIfNeeded()
            }
        }
    }

    fun finishItemModeSession() {
        itemAiJob?.cancel()
        itemAiJob = null
        viewModelScope.launch(Dispatchers.Default) {
            val outcome = synchronized(itemStateLock) {
                val state = _uiState.value
                val session = state.itemModeSession ?: return@synchronized null
                if (session.isFinished) return@synchronized null
                itemModeCoordinator.finishSession(
                    session = session,
                    currentProgress = state.itemModeProgress,
                    localPlayerId = state.profile.publicKeyHex,
                    progressSeat = resolveItemModeProgressSeat(session, state)
                )
            } ?: return@launch
            applyItemModeOutcome(outcome, clearDrafts = true)
        }
    }

    fun buildItemModeReplayEntry(): MatchHistoryEntry? {
        val session = _uiState.value.itemModeSession ?: return null
        return itemModeCoordinator.buildHistoryEntry(session)
    }

    fun setItemModeSandboxAllUnlocked(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = _uiState.value.itemModeProgress.copy(sandboxAllUnlocked = enabled)
            storage.saveItemUnlockProgress(updated)
            synchronized(itemStateLock) {
                val curSession = _uiState.value.itemModeSession
                _uiState.value = _uiState.value.copy(
                    itemModeProgress = updated,
                    itemModeSession = curSession?.copy(availablePool = updated.unlockedItems())
                )
            }
        }
    }

    fun dismissItemModeNewlyUnlocked() {
        _uiState.value = _uiState.value.copy(itemModeNewlyUnlocked = emptyList())
    }

    fun dismissItemModeSplash() {
        synchronized(itemStateLock) {
            _uiState.value = _uiState.value.copy(itemModePendingItemSplash = null)
        }
        schedulePendingItemModeAiTurnsIfNeeded()
    }

    fun exportActiveItemModeMessageTurn(): Pair<String, String>? {
        val session = _uiState.value.itemModeSession ?: return null
        val code = runCatching { ItemModeSessionCodec.encodeCompactTurnCode(session) }.getOrNull() ?: return null
        val body = ItemModeSessionCodec.formatShareMessage(session, code)
        lastHandledTurnCode = code
        return code to body
    }

    fun exportActiveItemModeUhfBytes(): ByteArray? {
        val session = _uiState.value.itemModeSession ?: return null
        return runCatching { ItemModeSessionCodec.encodeCompactBytes(session) }.getOrNull()
    }

    fun importItemModeTurnCode(rawCodeOrLink: String, targetMode: ConnectionMode = ConnectionMode.SMS_MMS_RCS): Boolean {
        val decoded = runCatching { ItemModeSessionCodec.decodeCompactTurnCode(rawCodeOrLink) }.getOrNull()
            ?: return false
        return applyIncomingItemModeSession(decoded, targetMode)
    }

    fun importItemModeUhfBytes(bytes: ByteArray): Boolean {
        val decoded = runCatching { ItemModeSessionCodec.decodeCompactBytes(bytes) }.getOrNull()
            ?: return false
        return applyIncomingItemModeSession(decoded, ConnectionMode.UHF_RADIO)
    }

    private fun applyIncomingItemModeTurnCode(rawCode: String, targetMode: ConnectionMode): Boolean {
        val decoded = runCatching { ItemModeSessionCodec.decodeCompactTurnCode(rawCode) }.getOrNull()
            ?: return false
        return applyIncomingItemModeSession(decoded, targetMode)
    }

    private fun applyIncomingItemModeSession(
        rawSession: com.competitivewords.core.engine.ItemModeEngine.ItemModeSession,
        targetMode: ConnectionMode
    ): Boolean {
        val hydrated = hydrateItemModeSessionLexicons(rawSession)
        // The next turn of a game that was set aside brings it back, so an older turn can't replace it.
        resumeSetAsideGame(hydrated.sessionId)
        val cur = _uiState.value.itemModeSession
        if (cur != null && cur.sessionId == hydrated.sessionId) {
            val curRev = ItemModeSessionCodec.syncRevision(cur)
            val newRev = ItemModeSessionCodec.syncRevision(hydrated)
            val finishingTransition = hydrated.isFinished && !cur.isFinished
            if (newRev < curRev || (!finishingTransition && newRev == curRev)) {
                return false
            }
        }
        val localPeerId = _uiState.value.profile.publicKeyHex
        val existingBoundSeat = if (cur?.sessionId == hydrated.sessionId) _uiState.value.itemModeLocalSeatIndex else null
        val resolvedSeat = existingBoundSeat
            ?: hydrated.seats.firstOrNull {
                it.kind == PlayerKind.HUMAN && matchesLocalPlayerId(it.playerId, localPeerId)
            }?.seatIndex
            ?: hydrated.activeSeatIndex.takeIf { hydrated.activeSeat().kind == PlayerKind.HUMAN }
            ?: hydrated.humanSeatIndex()

        synchronized(itemStateLock) {
            _uiState.value = _uiState.value.copy(
                connectionMode = targetMode,
                lobbyGameVariant = LobbyGameVariant.ITEM_MODE,
                lobbyItemModeEnabled = true,
                activeRuleset = hydrated.ruleset,
                lobbySeats = hydrated.seats,
                itemModeSession = hydrated,
                itemModeConnectionMode = targetMode,
                itemModeLocalSeatIndex = resolvedSeat,
                itemModeHandoffSeatName = itemModeSharedPhoneHandoffName(_uiState.value, hydrated),
                itemModeDrafts = emptyList(),
                itemModeBlankExchanges = emptyList(),
                itemModePreview = null,
                itemModeBusy = false,
                statusMessage = res().getString(
                    if (targetMode == ConnectionMode.UHF_RADIO) R.string.uhf_turn_received_status
                    else R.string.sms_turn_loaded_status,
                    hydrated.activeSeat().displayName
                )
            )
        }
        if (isLocalItemModePlayersTurn(hydrated, _uiState.value) && sfxEnabled()) {
            GameSoundEffects.playTurnReady()
        }
        bumpWebStateVersion()
        recordRemotelyFinishedItemMode(hydrated)
        return true
    }

    private fun broadcastLiveItemModeSync() {
        val session = _uiState.value.itemModeSession ?: return
        val code = runCatching { ItemModeSessionCodec.encodeCompactTurnCode(session) }.getOrNull() ?: return
        val packet = com.competitivewords.core.protocol.PeerMessage.TurnStateSync(
            matchId = session.sessionId,
            turnNumber = ItemModeSessionCodec.syncRevision(session),
            encodedTurnCode = code
        )
        val relay = liveTurnRelayTransport ?: reliableWrapper
        relay?.broadcast(packet)
    }

    private fun applyItemModeOutcome(
        outcome: ItemModeCoordinator.StepOutcome,
        clearDrafts: Boolean,
        playChime: Boolean = false,
        prevActiveSeat: Int = -1
    ) {
        synchronized(itemStateLock) {
            val state = _uiState.value
            val prevMaxSeq = state.itemModeSession?.recentEvents?.maxOfOrNull { it.sequenceNumber } ?: 0
            val newItemActivation = outcome.session.recentEvents
                .lastOrNull { it.isItemActivation && it.sequenceNumber > prevMaxSeq }
            val mergedUnlocked = if (outcome.newlyUnlocked.isNotEmpty()) {
                (state.itemModeNewlyUnlocked + outcome.newlyUnlocked).distinct()
            } else {
                state.itemModeNewlyUnlocked
            }
            val nextHandoffName = if (
                state.itemModeConnectionMode == ConnectionMode.PASS_AND_PLAY &&
                outcome.session.isMultiHuman() &&
                !outcome.session.isFinished &&
                !outcome.session.isFrenzyActive &&
                outcome.session.activeSeat().kind == PlayerKind.HUMAN &&
                prevActiveSeat >= 0 &&
                outcome.session.activeSeatIndex != prevActiveSeat
            ) {
                outcome.session.activeSeat().displayName
            } else if (state.itemModeConnectionMode != ConnectionMode.PASS_AND_PLAY) {
                itemModeSharedPhoneHandoffName(state, outcome.session)
            } else {
                state.itemModeHandoffSeatName
            }
            _uiState.value = state.copy(
                itemModeSession = outcome.session,
                itemModeDrafts = if (clearDrafts) emptyList() else state.itemModeDrafts,
                itemModeBlankExchanges = if (clearDrafts) emptyList() else state.itemModeBlankExchanges,
                itemModePreview = if (clearDrafts) null else state.itemModePreview,
                itemModeProgress = outcome.updatedProgress ?: state.itemModeProgress,
                itemModeNewlyUnlocked = mergedUnlocked,
                itemModePendingItemSplash = newItemActivation ?: state.itemModePendingItemSplash,
                itemModeHandoffSeatName = nextHandoffName,
                achievements = outcome.updatedAchievements ?: state.achievements,
                matchHistory = outcome.savedHistory ?: state.matchHistory
            )
        }
        val stateAfter = _uiState.value
        val cloudRoom = stateAfter.itemModeActiveFirebaseRoom
        if (cloudRoom != null && stateAfter.itemModeConnectionMode == ConnectionMode.FIREBASE_CLOUD) {
            firebaseCoordinator.publishItemModeCloudState(cloudRoom, outcome.session)
        }
        if (stateAfter.itemModeConnectionMode == ConnectionMode.LOCAL_WEB_HOST) {
            bumpWebStateVersion()
        }
        if (stateAfter.itemModeConnectionMode == ConnectionMode.LAN_WIFI ||
            stateAfter.itemModeConnectionMode == ConnectionMode.NEARBY_OFFLINE ||
            stateAfter.itemModeConnectionMode == ConnectionMode.USB_DIRECT ||
            stateAfter.itemModeConnectionMode == ConnectionMode.INTERNET_WEBRTC
        ) {
            broadcastLiveItemModeSync()
        }
        if (outcome.newlyUnlockedAchievements.isNotEmpty()) {
            if (sfxEnabled()) GameSoundEffects.playBadgeUnlocked()
            syncPlayGamesProgress()
        } else if (playChime && sfxEnabled()) {
            GameSoundEffects.playWordScored(isBigScore = false)
        }
        if (outcome.persistenceFailed) {
            postStatus(res().getString(R.string.item_mode_save_failed))
        }
        outcome.unsavedHistoryEntry?.let(::retryItemModeHistorySave)
    }

    /** Retries writing a finished Item Mode match to history; the write replaces any copy, so repeats are safe. */
    private fun retryItemModeHistorySave(entry: MatchHistoryEntry) {
        val generation = localDataGeneration.get()
        val job = viewModelScope.launch(Dispatchers.IO) {
            for (waitMs in longArrayOf(2_000L, 10_000L, 30_000L)) {
                delay(waitMs)
                // Serialized with the local-data clear: a retry never writes a match back after a clear.
                val saved = historyRetryClearLock.withLock {
                    if (localDataGeneration.get() != generation) return@launch
                    itemModeCoordinator.retryHistorySave(entry)
                } ?: continue
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(matchHistory = saved)
                }
                return@launch
            }
        }
        synchronized(itemHistoryRetryJobs) { itemHistoryRetryJobs += job }
        job.invokeOnCompletion { synchronized(itemHistoryRetryJobs) { itemHistoryRetryJobs -= job } }
    }

    private val itemHistoryRetryJobs = mutableSetOf<Job>()
    private val historyRetryClearLock = kotlinx.coroutines.sync.Mutex()
    private val localDataGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    private fun schedulePendingItemModeAiTurnsIfNeeded() {
        val state0 = _uiState.value
        val cur = state0.itemModeSession ?: return
        if (state0.itemModePendingItemSplash != null) return
        if (cur.isFinished || cur.isFrenzyActive || cur.activeSeat().kind != PlayerKind.AI) return
        if (itemAiJob?.isActive == true) return
        itemAiJob = viewModelScope.launch(Dispatchers.Default) {
            try {
                while (true) {
                    val latestState = _uiState.value
                    val snap = latestState.itemModeSession ?: break
                    if (latestState.itemModePendingItemSplash != null) break
                    if (snap.isFinished || snap.isFrenzyActive || snap.activeSeat().kind != PlayerKind.AI) break
                    delay(550L)
                    var prevSeat = -1
                    val outcome = synchronized(itemStateLock) {
                        val latest = _uiState.value
                        val s = latest.itemModeSession ?: return@synchronized null
                        if (latest.itemModePendingItemSplash != null) return@synchronized null
                        if (s.isFinished || s.isFrenzyActive || s.activeSeat().kind != PlayerKind.AI) {
                            return@synchronized null
                        }
                        prevSeat = s.activeSeatIndex
                        itemModeCoordinator.runAiTurn(
                            session = s,
                            currentProgress = latest.itemModeProgress,
                            localPlayerId = latest.profile.publicKeyHex,
                            progressSeat = resolveItemModeProgressSeat(s, latest)
                        )
                    } ?: break
                    // Left while the computer was thinking: the game must not come back by itself.
                    if (_uiState.value.itemModeSession?.sessionId != outcome.session.sessionId) break
                    applyItemModeOutcome(outcome, clearDrafts = true, prevActiveSeat = prevSeat)
                    if (_uiState.value.itemModePendingItemSplash != null) break
                    if (outcome.session.isFinished || outcome.session.isFrenzyActive) break
                }
            } finally {
                itemAiJob = null
            }
        }
    }

    // ---- Portable Replay Import (CWR2:... code or competitivewords://replay deep link) ----

    fun importSharedReplay(rawCodeOrLink: String): String? {
        if (com.competitivewords.core.util.ReplayCodec.isLegacyCode(rawCodeOrLink)) {
            postStatus("This replay link uses an older unsupported format (CWR1). Ask the sender to re-export it from the latest version.")
            return null
        }
        val decoded = runCatching {
            com.competitivewords.core.util.ReplayCodec.decode(rawCodeOrLink)
        }.getOrNull() ?: return null
        val entry = ReplayShareHelper.fromPortableReplay(decoded)
        val updatedHistory = storage.saveMatchHistoryEntry(entry)
        _uiState.value = _uiState.value.copy(matchHistory = updatedHistory)
        return entry.matchId
    }

    // ---- Google Play Games Services v2 ----

    fun attachPlayGamesActivity(activity: Activity) {
        playGamesCoordinator.attachActivity(activity) {
            syncPlayGamesProgress()
        }
    }

    fun detachPlayGamesActivity(activity: Activity) {
        playGamesCoordinator.detachActivity(activity)
    }

    fun signInToPlayGames() {
        if (!_uiState.value.playGamesStatus.isConfigured) {
            postStatus(res().getString(R.string.pgs_not_ready_msg))
            return
        }
        playGamesCoordinator.signIn { ok, err ->
            if (ok) {
                syncPlayGamesProgress()
            } else if (!err.isNullOrBlank()) {
                postStatus(res().getString(R.string.pgs_error, err))
            }
        }
    }

    fun syncPlayGamesProgress() {
        val state = _uiState.value
        if (!state.playGamesStatus.isConfigured || !state.playGamesStatus.isSignedIn) return
        playGamesCoordinator.syncAchievements(state.achievements)
        playGamesCoordinator.syncLeaderboards(
            eloRating = if (state.analytics.competitiveMatches > 0) state.analytics.peakElo else 0,
            bestWordScore = state.stats.highestWordScore,
            bestSolitaireScore = state.dailyProgress.solitaireBestScore,
            bestDailyScore = state.dailyProgress.bestDailyScore,
            aiLadderCleared = state.aiLadder.clearedCount
        )
    }

    fun openPlayGamesAchievements(onLaunchIntent: (Intent) -> Unit) {
        val status = _uiState.value.playGamesStatus
        if (!status.isConfigured) {
            postStatus(res().getString(R.string.pgs_not_ready_msg))
            return
        }
        if (!status.isSignedIn) {
            signInToPlayGames()
            return
        }
        playGamesCoordinator.fetchAchievementsIntent(
            onIntent = onLaunchIntent,
            onUnavailable = { err ->
                if (!err.isNullOrBlank()) postStatus(res().getString(R.string.pgs_error, err))
            }
        )
    }

    fun openPlayGamesLeaderboards(onLaunchIntent: (Intent) -> Unit) {
        val status = _uiState.value.playGamesStatus
        if (!status.isConfigured) {
            postStatus(res().getString(R.string.pgs_not_ready_msg))
            return
        }
        if (!status.isSignedIn) {
            signInToPlayGames()
            return
        }
        playGamesCoordinator.fetchLeaderboardsIntent(
            onIntent = onLaunchIntent,
            onUnavailable = { err ->
                if (!err.isNullOrBlank()) postStatus(res().getString(R.string.pgs_error, err))
            }
        )
    }

    // Save and Restore exclude each other from the accepted tap until the final result, including
    // the local export before a save and the local import after a restore.
    private val playGamesBackupGuard = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun beginPlayGamesBackup(): Boolean {
        if (!playGamesBackupGuard.compareAndSet(false, true)) return false
        _uiState.value = _uiState.value.copy(playGamesBackupBusy = true)
        return true
    }

    private fun endPlayGamesBackup() {
        playGamesBackupGuard.set(false)
        _uiState.value = _uiState.value.copy(playGamesBackupBusy = false)
    }

    fun saveBackupToPlayGamesCloud() {
        val status = _uiState.value.playGamesStatus
        if (!status.isConfigured) {
            postStatus(res().getString(R.string.pgs_not_ready_msg))
            return
        }
        if (!status.isSignedIn) {
            signInToPlayGames()
            return
        }
        if (!beginPlayGamesBackup()) return
        viewModelScope.launch {
            val json = try {
                withContext(Dispatchers.IO) { storage.exportBackupJson(includeDeviceSecrets = false) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                endPlayGamesBackup()
                throw e
            } catch (e: Exception) {
                endPlayGamesBackup()
                postStatus(res().getString(R.string.pgs_error, e.message ?: "Export failed"))
                return@launch
            }
            val state = _uiState.value
            val desc = "${state.profile.displayName} • ${state.stats.wins}W • ${state.achievements.count { it.isUnlocked }} badges"
            playGamesCoordinator.saveCloudBackup(json, desc) { ok, err ->
                endPlayGamesBackup()
                if (ok) {
                    postStatus(res().getString(R.string.pgs_cloud_save_ok))
                } else {
                    postStatus(res().getString(R.string.pgs_error, err ?: "Sync failed"))
                }
            }
        }
    }

    fun restoreBackupFromPlayGamesCloud() {
        val status = _uiState.value.playGamesStatus
        if (!status.isConfigured) {
            postStatus(res().getString(R.string.pgs_not_ready_msg))
            return
        }
        if (!status.isSignedIn) {
            signInToPlayGames()
            return
        }
        if (!beginPlayGamesBackup()) return
        playGamesCoordinator.loadCloudBackup(
            onLoaded = { rawJson ->
                if (rawJson.isNullOrBlank()) {
                    endPlayGamesBackup()
                    postStatus(res().getString(R.string.pgs_cloud_empty))
                    return@loadCloudBackup
                }
                viewModelScope.launch {
                    val result = try {
                        withContext(Dispatchers.IO) { storage.importBackupJson(rawJson) }
                    } finally {
                        endPlayGamesBackup()
                    }
                    result.onSuccess { sections ->
                        val acc = storage.loadAccessibilitySettings()
                        val newRes = AppLocalization.localizedResourcesFor(getApplication(), acc.appLanguageCode)
                        val prof = storage.loadOrCreateProfile(newRes.getString(R.string.label_player_default))
                        val rulesets = storage.loadRulesets()
                        val active = rulesets.first().let { r ->
                            if (r.lexiconRefs.isEmpty()) r.copy(lexiconRefs = _uiState.value.installedLexicons.take(1)) else r
                        }
                        _uiState.value = _uiState.value.copy(
                            profile = prof,
                            savedRulesets = rulesets,
                            activeRuleset = active,
                            matchHistory = storage.loadHistory(),
                            stats = storage.computeStats(prof.publicKeyHex),
                            analytics = storage.computeAnalytics(prof.publicKeyHex),
                            aiLadder = storage.computeAiLadderProgress(prof.publicKeyHex),
                            dailyProgress = storage.loadDailyProgress(),
                            achievements = storage.loadAchievements(prof.publicKeyHex).also { ev ->
                                storage.syncItemProgressWithAchievements(ev.updatedUnlockMap.keys)
                            }.items,
                            hintedMatchIds = storage.loadHintedMatchIds(),
                            duplicateStats = storage.loadDuplicateStats(),
                            growingBoardStats = storage.loadGrowingBoardStats(),
                            itemModeProgress = storage.loadItemUnlockProgress(),
                            pinnedRulesetIds = storage.loadPinnedRulesetIds(),
                            wordBank = storage.loadWordBank(),
                            networkSettings = storage.loadNetworkSettings(),
                            accessibilitySettings = acc,
                            quickPlaySettings = storage.loadQuickPlaySettings(),
                            savedMatches = storage.loadInProgressMatches(prof.publicKeyHex),
                            lobbySeats = defaultLobbySeats(prof, newRes),
                            statusMessage = newRes.getString(R.string.pgs_cloud_restore_ok, sections)
                        )
                        bumpWebStateVersion()
                        syncPlayGamesProgress()
                    }.onFailure { err ->
                        postStatus(res().getString(R.string.pgs_error, err.message ?: "Invalid snapshot"))
                    }
                }
            },
            onError = { err ->
                endPlayGamesBackup()
                postStatus(res().getString(R.string.pgs_error, err ?: "Restore failed"))
            }
        )
    }

    private fun refreshHistoryAndStats() {
        val pk = _uiState.value.profile.publicKeyHex
        _uiState.value = _uiState.value.copy(
            matchHistory = storage.loadHistory(),
            stats = storage.computeStats(pk),
            analytics = storage.computeAnalytics(pk),
            aiLadder = storage.computeAiLadderProgress(pk)
        )
    }

    private fun recordMatchAchievements(finished: MatchState) {
        val state = _uiState.value
        val eval = storage.recordMatchForAchievements(
            state = finished,
            localPlayerId = state.profile.publicKeyHex,
            dailyProgress = state.dailyProgress,
            customRulesetCount = state.savedRulesets.count { !it.isBuiltIn },
            isWord = activeLexicon?.let { lex -> { word: String -> lex.isValidWord(word) } }
        )
        val (syncedItemProg, _) = storage.syncItemProgressWithAchievements(eval.updatedUnlockMap.keys)
        if (eval.newlyUnlocked.isNotEmpty() && sfxEnabled()) {
            GameSoundEffects.playBadgeUnlocked()
        }
        // Update Best-of-3 series state if active
        val updatedSeries = state.activeSeries?.let { series ->
            val mySeat = finished.seats.firstOrNull { it.playerId == state.profile.publicKeyHex }
            if (mySeat != null && finished.seats.size > 1) {
                val winners = MatchStandings.winningSeats(finished.scores, finished.resignedSeats)
                series.recordOutcome(
                    matchId = finished.matchId,
                    humanWon = winners == setOf(mySeat.seatIndex),
                    isDraw = winners.size > 1 && mySeat.seatIndex in winners
                )
            } else {
                series
            }
        }
        _uiState.value = _uiState.value.copy(
            achievements = eval.items,
            newlyUnlockedBadges = eval.newlyUnlocked,
            newlyUnlockedMatchId = if (eval.newlyUnlocked.isNotEmpty()) finished.matchId else null,
            itemModeProgress = syncedItemProg,
            activeSeries = updatedSeries
        )
        syncPlayGamesProgress()
    }

    private fun recordAchievementProgress(
        transform: (com.competitivewords.core.engine.AchievementStatsSnapshot) -> com.competitivewords.core.engine.AchievementStatsSnapshot
    ) {
        val pk = _uiState.value.profile.publicKeyHex
        val eval = storage.updateAchievementStats(pk, transform)
        if (eval.newlyUnlocked.isNotEmpty() && sfxEnabled()) {
            GameSoundEffects.playBadgeUnlocked()
        }
        val (syncedItemProg, _) = storage.syncItemProgressWithAchievements(eval.updatedUnlockMap.keys)
        _uiState.value = _uiState.value.copy(
            achievements = eval.items,
            newlyUnlockedBadges = if (eval.newlyUnlocked.isNotEmpty()) {
                (_uiState.value.newlyUnlockedBadges + eval.newlyUnlocked).distinctBy { it.id }
            } else {
                _uiState.value.newlyUnlockedBadges
            },
            itemModeProgress = syncedItemProg
        )
        if (eval.newlyUnlocked.isNotEmpty()) {
            syncPlayGamesProgress()
        }
    }

    fun recordPuzzleExported() {
        recordAchievementProgress { it.copy(puzzlesExported = it.puzzlesExported + 1) }
    }

    // ---------- Replay "Branch & Play From Here" Sandbox ----------

    fun branchMatchFromReplayFrame(
        entry: MatchHistoryEntry,
        boardAtFrame: Board,
        scoresAtFrame: Map<Int, Int>,
        turnNumberAtFrame: Int
    ): Boolean {
        val installed = _uiState.value.installedLexicons
        val baseRuleset = entry.rulesetSnapshot ?: Ruleset.classic().copy(
            boardWidth = boardAtFrame.width,
            boardHeight = boardAtFrame.height,
            topology = boardAtFrame.topology,
            rackSize = entry.rackSize,
            fullRackBonus = entry.fullRackBonus
        )
        val resolvedLexRefs = baseRuleset.lexiconRefs.ifEmpty {
            baseRuleset.languageCodes.mapNotNull { lang ->
                installed.firstOrNull { it.languageCode.equals(lang, ignoreCase = true) }
            }.ifEmpty { installed.take(1) }
        }
        val ruleset = baseRuleset.copy(lexiconRefs = resolvedLexRefs)
        val profile = _uiState.value.profile
        val originalAiTier = entry.seatsSnapshot
            .firstOrNull { it.kind == PlayerKind.AI }?.aiTier
            ?: _uiState.value.quickPlaySettings.aiTier
        val aiSeat = PlayerSeat(
            seatIndex = 1,
            playerId = "ai-tier-$originalAiTier",
            displayName = AppLocalization.computerSeatName(res(), originalAiTier),
            kind = PlayerKind.AI,
            aiTier = originalAiTier,
            aiRunnerPeerId = profile.publicKeyHex,
            aiStyle = _uiState.value.quickPlaySettings.aiStyle
        )
        val seats = listOf(
            PlayerSeat(0, profile.publicKeyHex, profile.displayName, PlayerKind.HUMAN),
            aiSeat
        )

        // Build remaining tile pool by subtracting tiles already placed on boardAtFrame
        val fullBag = LanguageRegistry.resolveTileDistribution(ruleset).expandToBagTiles().toMutableList()
        var nextFreshId = (fullBag.maxOfOrNull { it.id } ?: 1000) + 1000
        for (placed in boardAtFrame.placedTiles.values) {
            val idx = if (placed.tile.isBlank) {
                fullBag.indexOfFirst { it.isBlank }
            } else {
                fullBag.indexOfFirst { !it.isBlank && it.symbol.equals(placed.tile.symbol, ignoreCase = true) }
            }
            if (idx >= 0) fullBag.removeAt(idx)
        }
        // Ensure unique tile IDs that don't collide with tiles already on the board
        val usedBoardIds = boardAtFrame.placedTiles.values.map { it.tile.id }.toSet()
        val cleanPool = fullBag.map { tile ->
            if (tile.id in usedBoardIds) tile.copy(id = nextFreshId++) else tile
        }.shuffled(Random.Default)
        val bagQueue = ArrayDeque(cleanPool)
        val humanRack = buildList { repeat(minOf(ruleset.rackSize, bagQueue.size)) { add(bagQueue.removeFirst()) } }
        val aiRack = buildList { repeat(minOf(ruleset.rackSize, bagQueue.size)) { add(bagQueue.removeFirst()) } }
        if (humanRack.isEmpty()) {
            _uiState.value = _uiState.value.copy(
                statusMessage = res().getString(R.string.replay_branch_no_tiles_left)
            )
            return false
        }

        val myOrigSeat = entry.playerIdsBySeat.entries.firstOrNull { it.value == profile.publicKeyHex }?.key ?: 0
        val oppOrigSeat = entry.playerIdsBySeat.keys.firstOrNull { it != myOrigSeat } ?: 1
        val branchScores = mapOf(
            0 to (scoresAtFrame[myOrigSeat] ?: 0),
            1 to (scoresAtFrame[oppOrigSeat] ?: 0)
        )

        synchronized(hostStateLock) {
            val lex = lexiconRepo.buildCompositeLexicon(
                lexiconIds = ruleset.lexiconRefs.map { it.id },
                splitDigraphs = ruleset.splitDigraphsInMixedLanguage && ruleset.languageCodes.size > 1,
                overrides = ruleset.wordOverrides
            )
            activeLexicon = lex
            activeDailyIsoDate = null
            recentCommentaryIds.clear()
            soloHumanTurnSnapshots.clear()
            latestWebCommentary = null
            localBagTiles = bagQueue
            currentMatchInitialBag = emptyList()

            val branchMatchId = "branch-${UUID.randomUUID().toString().take(12)}"
            // The branch starts with the points and words of the original, so it starts with its hints too.
            if (entry.ownerUsedHints) noteOwnHint(branchMatchId)
            val nextTurnNumber = (turnNumberAtFrame + 1).coerceAtLeast(1)
            val branchPendingShift = if (ruleset.isShiftyMode) {
                com.competitivewords.core.engine.ShiftyBoardEngine.pickNextShift(
                    board = boardAtFrame,
                    matchId = branchMatchId,
                    ruleset = ruleset,
                    triggerAfterTurnNumber = nextTurnNumber + ruleset.shiftyIntervalTurns - 1,
                    previousShift = null
                )
            } else {
                null
            }
            val state = MatchState(
                matchId = branchMatchId,
                ruleset = ruleset,
                board = boardAtFrame,
                seats = seats,
                scores = branchScores,
                racks = mapOf(0 to humanRack, 1 to aiRack),
                rackCounts = mapOf(0 to humanRack.size, 1 to aiRack.size),
                remainingBagCount = bagQueue.size,
                activeSeatIndex = 0,
                turnNumber = nextTurnNumber,
                consecutiveScorelessTurns = 0,
                status = MatchStatus.IN_PROGRESS,
                pendingBoardShift = branchPendingShift
            )

            _uiState.value = _uiState.value.copy(
                connectionMode = ConnectionMode.PASS_AND_PLAY,
                activeRuleset = ruleset,
                lobbySeats = seats,
                activeMatch = applyActiveRackSortIfNeeded(state),
                draftPlacements = emptyList(),
                draftBlankExchanges = emptyList(),
                livePreview = null,
                selectedCursor = boardAtFrame.startZone.squares().firstOrNull(),
                pendingBlankCoord = null,
                pendingAmbiguousLoop = null,
                handoffSeatName = null,
                inspectedTile = null,
                aiCommentary = null,
                hintLoading = false,
                activeHint = null,
                coachingLoading = false,
                missedPlayCoaching = null,
                missedPlaysCoaching = emptyList(),
                coachingEvaluatedMatchId = null,
                newlyUnlockedBadges = emptyList(),
                newlyUnlockedMatchId = null,
                isReplayingSameTiles = true, // Sandbox branches are always unrated for Elo
                usedHintsInActiveMatch = entry.usedHints,
                statusMessage = res().getString(R.string.replay_branch_started)
            )
            persistCurrentMatch(state)
            bumpWebStateVersion()
        }
        return true
    }

    fun branchDuplicateFromReplayFrame(
        entry: MatchHistoryEntry,
        boardAtFrame: Board,
        turnNumberAtFrame: Int
    ): Boolean {
        val installed = _uiState.value.installedLexicons
        val baseRuleset = entry.rulesetSnapshot ?: Ruleset.classic().copy(
            boardWidth = boardAtFrame.width,
            boardHeight = boardAtFrame.height,
            topology = boardAtFrame.topology,
            rackSize = entry.rackSize,
            fullRackBonus = entry.fullRackBonus
        )
        val resolvedLexRefs = baseRuleset.lexiconRefs.ifEmpty {
            baseRuleset.languageCodes.mapNotNull { lang ->
                installed.firstOrNull { it.languageCode.equals(lang, ignoreCase = true) }
            }.ifEmpty { installed.take(1) }
        }
        // Duplicate mode never mixes with Shifty board shifting.
        val ruleset = baseRuleset.copy(
            lexiconRefs = resolvedLexRefs,
            shiftyIntervalTurns = 0
        )
        val originalAiTier = entry.seatsSnapshot
            .firstOrNull { it.kind == PlayerKind.AI }?.aiTier
            ?: _uiState.value.quickPlaySettings.aiTier
        val priorTurns = entry.playTurnRecords.filter { it.turnNumber <= turnNumberAtFrame }
        val started = duplicateCoordinator.startSessionFromBoard(
            ruleset = ruleset,
            initialBoard = boardAtFrame,
            aiTier = originalAiTier,
            initialTurnHistory = priorTurns,
            startingRoundNumber = (turnNumberAtFrame + 1).coerceAtLeast(1)
        )
        if (started == null) {
            _uiState.value = _uiState.value.copy(
                statusMessage = res().getString(R.string.replay_branch_no_tiles_left)
            )
            return false
        }
        _uiState.value = _uiState.value.copy(
            duplicateSession = started.session,
            duplicateDrafts = emptyList(),
            duplicatePreview = null,
            duplicateLoading = false,
            statusMessage = res().getString(R.string.replay_branch_started)
        )
        viewModelScope.launch(Dispatchers.Default) { started.lexiconToWarm.root }
        return true
    }

    // ---------- Daily One-Move Tactical Puzzle ----------

    private var dailyPuzzleLexicon: CompositeLexicon? = null

    fun loadDailyPuzzle(isoDate: String = LocalDate.now().toString()) {
        val current = _uiState.value.dailyPuzzle
        val langCode = _uiState.value.activeRuleset.languageCodes.firstOrNull() ?: "en"
        if (current != null && current.isoDate == isoDate && current.languageCode == langCode && dailyPuzzleLexicon != null) {
            return
        }
        _uiState.value = _uiState.value.copy(
            dailyPuzzleLoading = true,
            dailyPuzzleUnavailable = false,
            dailyPuzzleDrafts = emptyList(),
            dailyPuzzlePreview = null,
            dailyPuzzleAttempt = null,
            dailyPuzzleShowOptimal = false
        )
        viewModelScope.launch(Dispatchers.Default) {
            val installed = _uiState.value.installedLexicons
            val matchingRefs = installed.filter { it.languageCode.equals(langCode, ignoreCase = true) }
                .ifEmpty { installed.take(1) }
            val resolvedLang = matchingRefs.firstOrNull()?.languageCode ?: "en"
            val lex = lexiconRepo.buildCompositeLexicon(
                lexiconIds = matchingRefs.map { it.id },
                splitDigraphs = false,
                overrides = WordOverrideList("daily-puzzle", "Daily Puzzle")
            )
            dailyPuzzleLexicon = lex
            val spec = DailyPuzzleEngine.generateDailyPuzzle(
                isoDate = isoDate,
                languageCode = resolvedLang,
                lexicon = lex,
                lexiconRefs = matchingRefs
            )
            _uiState.value = _uiState.value.copy(
                dailyPuzzle = spec,
                dailyPuzzleLoading = false,
                dailyPuzzleUnavailable = spec == null,
                dailyPuzzleDrafts = emptyList(),
                dailyPuzzlePreview = null,
                dailyPuzzleAttempt = null,
                dailyPuzzleShowOptimal = false,
                dailyPuzzleRackOrder = spec?.rack.orEmpty()
            )
        }
    }

    /** True when [coord] is empty and on the same line as the tiles already drafted. */
    fun canPlaceDailyPuzzleTileAt(coord: Coord): Boolean {
        val spec = _uiState.value.dailyPuzzle ?: return false
        if (spec.board.tileAt(coord) != null) return false
        val current = _uiState.value.dailyPuzzleDrafts
        if (current.any { it.coord == coord }) return false
        return isCollinearWithDrafts(current, coord)
    }

    /** Returns true when the tile was added to the draft. */
    fun placeDailyPuzzleTile(tile: Tile, coord: Coord, assignedBlankSymbol: String? = null): Boolean {
        val spec = _uiState.value.dailyPuzzle ?: return false
        val lex = dailyPuzzleLexicon ?: return false
        if (spec.board.tileAt(coord) != null) return false
        val current = _uiState.value.dailyPuzzleDrafts
        if (current.any { it.coord == coord || it.tile.id == tile.id }) return false
        if (!isCollinearWithDrafts(current, coord)) return false
        val nextDrafts = current + DraftPlacement(coord, tile, assignedBlankSymbol)
        val preview = MatchEngine.previewPlay(
            state = DailyPuzzleEngine.buildPuzzleState(spec),
            seatIndex = 0,
            action = TurnAction.PlayWords(nextDrafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) }),
            lexicon = lex
        )
        _uiState.value = _uiState.value.copy(
            dailyPuzzleDrafts = nextDrafts,
            dailyPuzzlePreview = preview,
            dailyPuzzleAttempt = null
        )
        if (sfxEnabled()) GameSoundEffects.playTileTap()
        return true
    }

    fun removeDailyPuzzleDraftAt(coord: Coord) {
        val spec = _uiState.value.dailyPuzzle ?: return
        val lex = dailyPuzzleLexicon ?: return
        val nextDrafts = _uiState.value.dailyPuzzleDrafts.filterNot { it.coord == coord }
        val preview = if (nextDrafts.isEmpty()) null else MatchEngine.previewPlay(
            state = DailyPuzzleEngine.buildPuzzleState(spec),
            seatIndex = 0,
            action = TurnAction.PlayWords(nextDrafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) }),
            lexicon = lex
        )
        _uiState.value = _uiState.value.copy(
            dailyPuzzleDrafts = nextDrafts,
            dailyPuzzlePreview = preview,
            dailyPuzzleAttempt = null
        )
    }

    fun recallDailyPuzzleDrafts() {
        _uiState.value = _uiState.value.copy(
            dailyPuzzleDrafts = emptyList(),
            dailyPuzzlePreview = null,
            dailyPuzzleAttempt = null
        )
    }

    fun shuffleDailyPuzzleRack() {
        val rack = _uiState.value.dailyPuzzleRackOrder
        if (rack.size <= 1) return
        _uiState.value = _uiState.value.copy(dailyPuzzleRackOrder = rack.shuffled(Random.Default))
    }

    fun submitDailyPuzzleAttempt() {
        val spec = _uiState.value.dailyPuzzle ?: return
        val lex = dailyPuzzleLexicon ?: return
        val drafts = _uiState.value.dailyPuzzleDrafts
        if (drafts.isEmpty()) return
        val placements = drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) }
        val result = DailyPuzzleEngine.evaluateAttempt(spec, placements, lex)
        if (result.isValid) {
            val nextProgress = storage.recordDailyPuzzleAttempt(spec.isoDate, result.score, result.starsEarned)
            if (sfxEnabled()) {
                if (result.starsEarned >= 3) GameSoundEffects.playBingoFanfare()
                else GameSoundEffects.playWordScored(result.starsEarned >= 2)
            }
            _uiState.value = _uiState.value.copy(
                dailyPuzzleAttempt = result,
                dailyProgress = nextProgress
            )
            recordAchievementProgress {
                it.copy(
                    dailyAnyCompleted = it.dailyAnyCompleted + 1,
                    dailyPuzzleThreeStars = maxOf(it.dailyPuzzleThreeStars, nextProgress.firstTryThreeStarPuzzles)
                )
            }
        } else {
            if (sfxEnabled()) GameSoundEffects.playInvalidMove()
            _uiState.value = _uiState.value.copy(dailyPuzzleAttempt = result)
        }
    }

    fun toggleDailyPuzzleOptimalOverlay() {
        _uiState.value = _uiState.value.copy(dailyPuzzleShowOptimal = !_uiState.value.dailyPuzzleShowOptimal)
    }

    fun resetDailyPuzzleAttempt() {
        _uiState.value = _uiState.value.copy(
            dailyPuzzleDrafts = emptyList(),
            dailyPuzzlePreview = null,
            dailyPuzzleAttempt = null,
            dailyPuzzleShowOptimal = false
        )
    }

    // ---------- Daily Gridlock (15x15 Row/Column Shift Challenge) ----------

    private var gridlockLexicon: CompositeLexicon? = null
    // Bumped by every load and by leaving to the menu, so only the newest load can publish.
    private val gridlockLoadGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    fun openDailyGridlockMenu() {
        gridlockLoadGeneration.incrementAndGet()
        _uiState.value = _uiState.value.copy(
            gridlockSession = null,
            gridlockLoading = false
        )
    }

    fun loadDailyGridlock(
        isoDate: String = LocalDate.now().toString(),
        sizePreset: com.competitivewords.core.engine.GridlockEngine.GridSizePreset = _uiState.value.gridlockSizePreset
    ) {
        val current = _uiState.value.gridlockSession
        val langCode = _uiState.value.activeRuleset.languageCodes.firstOrNull() ?: "en"
        if (current != null &&
            current.isoDate == isoDate &&
            current.languageCode == langCode &&
            current.gridSizePreset == sizePreset &&
            gridlockLexicon != null
        ) {
            return
        }
        _uiState.value = _uiState.value.copy(gridlockLoading = true, gridlockSizePreset = sizePreset, gridlockUnavailableSize = null)
        val generation = gridlockLoadGeneration.incrementAndGet()
        viewModelScope.launch(Dispatchers.Default) {
            val installed = _uiState.value.installedLexicons
            val matchingRefs = installed.filter { it.languageCode.equals(langCode, ignoreCase = true) }
                .ifEmpty { installed.take(1) }
            val resolvedLang = resolveGridlockLanguage(installed, langCode)
            val lex = lexiconRepo.buildCompositeLexicon(
                lexiconIds = matchingRefs.map { it.id },
                splitDigraphs = false,
                overrides = WordOverrideList("daily-gridlock", "Daily Gridlock")
            )
            val session = com.competitivewords.core.engine.GridlockEngine.generateDailySession(
                isoDate = isoDate,
                languageCode = resolvedLang,
                lexicon = lex,
                sizePreset = sizePreset
            )
            withContext(Dispatchers.Main) {
                // A newer load or leaving the puzzle makes this result stale; the session and
                // its lexicon are published together or not at all.
                if (gridlockLoadGeneration.get() != generation) return@withContext
                gridlockLexicon = lex
                _uiState.value = _uiState.value.copy(
                    gridlockSession = session,
                    gridlockSizePreset = sizePreset,
                    gridlockLoading = false,
                    gridlockUnavailableSize = if (session == null) sizePreset.size else null
                )
            }
        }
    }

    fun shiftGridlock(
        axis: com.competitivewords.core.engine.GridlockEngine.ShiftAxis,
        index: Int,
        delta: Int
    ): Boolean {
        val session = _uiState.value.gridlockSession ?: return false
        val lex = gridlockLexicon ?: return false
        if (session.isSubmitted || (session.hasShiftLimit && session.shiftsRemaining <= 0)) return false
        val prevScore = session.currentEvaluation.totalScore
        val next = com.competitivewords.core.engine.GridlockEngine.applyShift(
            session = session,
            axis = axis,
            index = index,
            delta = delta,
            lexicon = lex
        )
        if (next === session) return false
        if (sfxEnabled()) {
            if (next.currentEvaluation.totalScore > prevScore + 15) {
                GameSoundEffects.playWordScored(next.currentEvaluation.totalScore >= next.twoStarThreshold)
            } else {
                GameSoundEffects.playTileTap()
            }
        }
        // Automatically save best progress only if a finite shift cap was reached
        if (next.hasShiftLimit && next.shiftsRemaining == 0) {
            val submitted = com.competitivewords.core.engine.GridlockEngine.submitSession(next)
            val nextProgress = storage.recordGridlockAttempt(
                isoDate = submitted.storageKey(),
                score = submitted.currentEvaluation.totalScore,
                wordCount = submitted.currentEvaluation.wordCount,
                stars = submitted.starsForScore()
            )
            if (sfxEnabled() && submitted.starsForScore() >= 3) {
                GameSoundEffects.playBingoFanfare()
            }
            _uiState.value = _uiState.value.copy(
                gridlockSession = submitted,
                dailyProgress = nextProgress
            )
            val earnedStars = submitted.starsForScore()
            recordAchievementProgress {
                it.copy(
                    dailyAnyCompleted = it.dailyAnyCompleted + 1,
                    gridlockCompleted = it.gridlockCompleted + 1,
                    gridlockThreeStars = it.gridlockThreeStars + if (earnedStars >= 3) 1 else 0
                )
            }
            syncCloudBackupNow(showStatus = false)
        } else {
            _uiState.value = _uiState.value.copy(gridlockSession = next)
        }
        return true
    }

    fun undoGridlockShift() {
        val session = _uiState.value.gridlockSession ?: return
        val lex = gridlockLexicon ?: return
        if (session.moveHistory.isEmpty() || session.isSubmitted) return
        val prev = com.competitivewords.core.engine.GridlockEngine.undoLastShift(session, lex)
        if (sfxEnabled()) GameSoundEffects.playTileTap()
        _uiState.value = _uiState.value.copy(gridlockSession = prev)
    }

    fun resetGridlock() {
        val session = _uiState.value.gridlockSession ?: return
        val reset = com.competitivewords.core.engine.GridlockEngine.resetSession(session)
        if (sfxEnabled()) GameSoundEffects.playTileTap()
        _uiState.value = _uiState.value.copy(gridlockSession = reset)
    }

    fun submitGridlock() {
        val session = _uiState.value.gridlockSession ?: return
        val submitted = com.competitivewords.core.engine.GridlockEngine.submitSession(session)
        val stars = submitted.starsForScore()
        val nextProgress = storage.recordGridlockAttempt(
            isoDate = submitted.storageKey(),
            score = submitted.currentEvaluation.totalScore,
            wordCount = submitted.currentEvaluation.wordCount,
            stars = stars
        )
        if (sfxEnabled()) {
            if (stars >= 3) GameSoundEffects.playBingoFanfare()
            else GameSoundEffects.playWordScored(stars >= 2)
        }
        _uiState.value = _uiState.value.copy(
            gridlockSession = submitted,
            dailyProgress = nextProgress
        )
        recordAchievementProgress {
            it.copy(
                dailyAnyCompleted = it.dailyAnyCompleted + 1,
                gridlockCompleted = it.gridlockCompleted + 1,
                gridlockThreeStars = it.gridlockThreeStars + if (stars >= 3) 1 else 0
            )
        }
        syncCloudBackupNow(showStatus = false)
    }

    // ---------- 4 New Solo Challenges (Daily Bridge, Daily Board Clear, Clear the Bag, Speed Blitz) ----------

    private var dailyBridgeLexicon: CompositeLexicon? = null
    private var boardClearLexicon: CompositeLexicon? = null
    private var clearBagLexicon: CompositeLexicon? = null
    private var speedBlitzLexicon: CompositeLexicon? = null
    private data class SpecialModeLaunchConfig(
        val modeKind: com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind,
        val seats: List<PlayerSeat>,
        val coopTargetScore: Int,
        val themeCategory: com.competitivewords.core.engine.ThemeModeEngine.ThemeCategory,
        val customTheme: com.competitivewords.core.engine.ThemeModeEngine.CustomThemeDictionary? = null,
        val themeRackSize: Int
    )

    private var specialModeLexicon: CompositeLexicon? = null
    private var lastSpecialModeConfig: SpecialModeLaunchConfig? = null

    private fun resolveSoloLanguageAndLexicon(overrideName: String): Triple<String, List<LexiconRef>, CompositeLexicon> {
        val langCode = _uiState.value.activeRuleset.languageCodes.firstOrNull() ?: "en"
        val installed = _uiState.value.installedLexicons
        val matchingRefs = installed.filter { it.languageCode.equals(langCode, ignoreCase = true) }
            .ifEmpty { installed.take(1) }
        val resolvedLang = matchingRefs.firstOrNull()?.languageCode ?: "en"
        val lex = lexiconRepo.buildCompositeLexicon(
            lexiconIds = matchingRefs.map { it.id },
            splitDigraphs = false,
            overrides = WordOverrideList(overrideName.lowercase().replace(" ", "-"), overrideName)
        )
        return Triple(resolvedLang, matchingRefs, lex)
    }

    fun loadDailyBridge(isoDate: String = LocalDate.now().toString()) {
        val cur = _uiState.value.dailyBridgeSession
        val lang = _uiState.value.activeRuleset.languageCodes.firstOrNull() ?: "en"
        if (cur != null && cur.isoDate == isoDate && cur.languageCode == lang && dailyBridgeLexicon != null) return
        _uiState.value = _uiState.value.copy(dailyBridgeLoading = true)
        viewModelScope.launch(Dispatchers.Default) {
            val (resolvedLang, refs, lex) = resolveSoloLanguageAndLexicon("Daily Bridge")
            dailyBridgeLexicon = lex
            val session = com.competitivewords.core.engine.DailyBridgeEngine.generateDaily(
                isoDate = isoDate,
                languageCode = resolvedLang,
                lexicon = lex,
                lexiconRefs = refs
            )
            _uiState.value = _uiState.value.copy(dailyBridgeSession = session, dailyBridgeLoading = false)
        }
    }

    fun previewDailyBridgePlay(placements: List<TilePlacementInput>): MatchEngine.MovePreviewResult? {
        val session = _uiState.value.dailyBridgeSession ?: return null
        val lex = dailyBridgeLexicon ?: return null
        return com.competitivewords.core.engine.DailyBridgeEngine.previewPlay(session, placements, lex)
    }

    fun playDailyBridge(placements: List<TilePlacementInput>) {
        val session = _uiState.value.dailyBridgeSession ?: return
        val lex = dailyBridgeLexicon ?: return
        val next = com.competitivewords.core.engine.DailyBridgeEngine.applyPlay(session, placements, lex)
        if (next === session) return
        if (sfxEnabled()) {
            if (next.isConnected) GameSoundEffects.playBingoFanfare() else GameSoundEffects.playWordScored(false)
        }
        if (next.isFinished) {
            val updatedProg = storage.recordBridgeAttempt(next.isoDate, next.totalScore, next.starsEarned())
            _uiState.value = _uiState.value.copy(dailyBridgeSession = next, dailyProgress = updatedProg)
            if (next.isConnected) {
                recordAchievementProgress {
                    it.copy(
                        dailyAnyCompleted = it.dailyAnyCompleted + 1,
                        bridgeConnectedCount = it.bridgeConnectedCount + 1
                    )
                }
            }
            syncCloudBackupNow(showStatus = false)
        } else {
            _uiState.value = _uiState.value.copy(dailyBridgeSession = next)
        }
    }

    fun swapDailyBridgeTiles(tileIds: List<Int>) {
        val session = _uiState.value.dailyBridgeSession ?: return
        val next = com.competitivewords.core.engine.DailyBridgeEngine.swapTiles(session, tileIds)
        _uiState.value = _uiState.value.copy(dailyBridgeSession = next)
    }

    fun resetDailyBridge() {
        val session = _uiState.value.dailyBridgeSession ?: return
        _uiState.value = _uiState.value.copy(
            dailyBridgeSession = com.competitivewords.core.engine.DailyBridgeEngine.resetSession(session)
        )
    }

    fun loadDailyBoardClear(isoDate: String = LocalDate.now().toString()) {
        val cur = _uiState.value.boardClearSession
        val lang = _uiState.value.activeRuleset.languageCodes.firstOrNull() ?: "en"
        if (cur != null && cur.isoDate == isoDate && cur.languageCode == lang && boardClearLexicon != null) return
        _uiState.value = _uiState.value.copy(boardClearLoading = true)
        viewModelScope.launch(Dispatchers.Default) {
            val (resolvedLang, _, lex) = resolveSoloLanguageAndLexicon("Daily Board Clear")
            boardClearLexicon = lex
            val session = com.competitivewords.core.engine.DailyBoardClearEngine.generateDaily(
                isoDate = isoDate,
                languageCode = resolvedLang,
                lexicon = lex
            )
            _uiState.value = _uiState.value.copy(boardClearSession = session, boardClearLoading = false)
        }
    }

    fun previewBoardClearPeel(coords: Set<Coord>): com.competitivewords.core.engine.DailyBoardClearEngine.PeelPreview? {
        val session = _uiState.value.boardClearSession ?: return null
        val lex = boardClearLexicon ?: return null
        return com.competitivewords.core.engine.DailyBoardClearEngine.evaluateRemoval(session, coords, lex)
    }

    fun applyBoardClearPeel(coords: Set<Coord>) {
        val session = _uiState.value.boardClearSession ?: return
        val lex = boardClearLexicon ?: return
        val next = com.competitivewords.core.engine.DailyBoardClearEngine.applyRemoval(session, coords, lex)
        if (next === session) return
        if (sfxEnabled()) {
            if (next.isFullyCleared) GameSoundEffects.playBingoFanfare() else GameSoundEffects.playWordScored(false)
        }
        if (next.isSubmitted) {
            val updatedProg = storage.recordBoardClearAttempt(next.isoDate, next.totalScore, next.starsEarned())
            _uiState.value = _uiState.value.copy(boardClearSession = next, dailyProgress = updatedProg)
            recordAchievementProgress {
                it.copy(
                    dailyAnyCompleted = it.dailyAnyCompleted + 1,
                    boardClearPerfectCount = it.boardClearPerfectCount + if (next.isFullyCleared) 1 else 0
                )
            }
            syncCloudBackupNow(showStatus = false)
        } else {
            _uiState.value = _uiState.value.copy(boardClearSession = next)
        }
    }

    fun undoBoardClear() {
        val session = _uiState.value.boardClearSession ?: return
        _uiState.value = _uiState.value.copy(
            boardClearSession = com.competitivewords.core.engine.DailyBoardClearEngine.undoLastRemoval(session)
        )
    }

    fun resetBoardClear() {
        val session = _uiState.value.boardClearSession ?: return
        _uiState.value = _uiState.value.copy(
            boardClearSession = com.competitivewords.core.engine.DailyBoardClearEngine.resetSession(session)
        )
    }

    fun submitBoardClear() {
        val session = _uiState.value.boardClearSession ?: return
        val submitted = com.competitivewords.core.engine.DailyBoardClearEngine.submitSession(session)
        val updatedProg = storage.recordBoardClearAttempt(submitted.isoDate, submitted.totalScore, submitted.starsEarned())
        _uiState.value = _uiState.value.copy(boardClearSession = submitted, dailyProgress = updatedProg)
        recordAchievementProgress {
            it.copy(
                dailyAnyCompleted = it.dailyAnyCompleted + 1,
                boardClearPerfectCount = it.boardClearPerfectCount + if (submitted.isFullyCleared) 1 else 0
            )
        }
        syncCloudBackupNow(showStatus = false)
    }

    fun startClearBagSolitaire() {
        viewModelScope.launch(Dispatchers.Default) {
            val (resolvedLang, refs, lex) = resolveSoloLanguageAndLexicon("Clear the Bag")
            val session = com.competitivewords.core.engine.ClearBagSolitaireEngine.startNew(
                languageCode = resolvedLang,
                lexiconRefs = refs
            )
            // On the main thread, where the rest of the screen's state changes, so neither overwrites the other.
            withContext(Dispatchers.Main) {
                clearBagLexicon = lex
                _uiState.value = _uiState.value.copy(clearBagSession = session)
            }
        }
    }

    fun previewClearBagPlay(placements: List<TilePlacementInput>): MatchEngine.MovePreviewResult? {
        val session = _uiState.value.clearBagSession ?: return null
        val lex = clearBagLexicon ?: return null
        return com.competitivewords.core.engine.ClearBagSolitaireEngine.previewPlay(session, placements, lex)
    }

    fun playClearBag(placements: List<TilePlacementInput>) {
        val session = _uiState.value.clearBagSession ?: return
        val lex = clearBagLexicon ?: return
        val next = com.competitivewords.core.engine.ClearBagSolitaireEngine.applyPlay(session, placements, lex)
        if (next === session) return
        if (sfxEnabled()) {
            if (next.isBagCleared) GameSoundEffects.playBingoFanfare() else GameSoundEffects.playWordScored(false)
        }
        if (next.isFinished) {
            val prog = storage.recordClearBagAttempt(next.totalScore, next.turnsTaken, next.isBagCleared)
            _uiState.value = _uiState.value.copy(clearBagSession = next, dailyProgress = prog)
            if (next.isBagCleared) {
                recordAchievementProgress { it.copy(clearBagClearedCount = it.clearBagClearedCount + 1) }
            }
            syncCloudBackupNow(showStatus = false)
        } else {
            _uiState.value = _uiState.value.copy(clearBagSession = next)
        }
    }

    fun swapClearBagTiles(tileIds: List<Int>) {
        val session = _uiState.value.clearBagSession ?: return
        _uiState.value = _uiState.value.copy(
            clearBagSession = com.competitivewords.core.engine.ClearBagSolitaireEngine.swapTiles(session, tileIds)
        )
    }

    fun finishClearBagEarly() {
        val session = _uiState.value.clearBagSession ?: return
        val ended = com.competitivewords.core.engine.ClearBagSolitaireEngine.finishEarly(session)
        val prog = storage.recordClearBagAttempt(ended.totalScore, ended.turnsTaken, ended.isBagCleared)
        _uiState.value = _uiState.value.copy(clearBagSession = ended, dailyProgress = prog)
        syncCloudBackupNow(showStatus = false)
    }

    fun retryClearBagSameSeed() {
        val session = _uiState.value.clearBagSession ?: return
        _uiState.value = _uiState.value.copy(
            clearBagSession = com.competitivewords.core.engine.ClearBagSolitaireEngine.retrySameBag(session)
        )
    }

    fun startSpeedBlitz() {
        val soloMultiplier = _uiState.value.accessibilitySettings.soloTimerMultiplier
        viewModelScope.launch(Dispatchers.Default) {
            val (resolvedLang, refs, lex) = resolveSoloLanguageAndLexicon("Speed Blitz")
            val baseSession = com.competitivewords.core.engine.SpeedBlitzEngine.startNew(
                languageCode = resolvedLang,
                lexiconRefs = refs
            )
            val session = if (soloMultiplier > 1.01f) {
                baseSession.copy(remainingMillis = (baseSession.remainingMillis * soloMultiplier).toLong())
            } else {
                baseSession
            }
            withContext(Dispatchers.Main) {
                speedBlitzLexicon = lex
                _uiState.value = _uiState.value.copy(speedBlitzSession = session)
            }
        }
    }

    fun tickSpeedBlitz(deltaMs: Long) {
        val session = _uiState.value.speedBlitzSession ?: return
        if (session.isFinished || session.isPaused) return
        if (_uiState.value.accessibilitySettings.soloTimerMultiplier <= 0.01f) {
            // Untimed / Practice accessibility mode keeps Speed Blitz playable without clock pressure
            _uiState.value = _uiState.value.copy(
                speedBlitzSession = session.copy(elapsedMillis = session.elapsedMillis + deltaMs)
            )
            return
        }
        val next = com.competitivewords.core.engine.SpeedBlitzEngine.tick(session, deltaMs)
        if (next.isFinished && !session.isFinished) {
            val prog = storage.recordBlitzScore(next.score)
            _uiState.value = _uiState.value.copy(speedBlitzSession = next, dailyProgress = prog)
            recordAchievementProgress { it.copy(bestSpeedBlitzScore = maxOf(it.bestSpeedBlitzScore, next.score)) }
            syncCloudBackupNow(showStatus = false)
        } else {
            _uiState.value = _uiState.value.copy(speedBlitzSession = next)
        }
    }

    fun previewSpeedBlitzPlay(placements: List<TilePlacementInput>): MatchEngine.MovePreviewResult? {
        val session = _uiState.value.speedBlitzSession ?: return null
        val lex = speedBlitzLexicon ?: return null
        return com.competitivewords.core.engine.SpeedBlitzEngine.previewPlay(session, placements, lex)
    }

    fun playSpeedBlitz(placements: List<TilePlacementInput>) {
        val session = _uiState.value.speedBlitzSession ?: return
        val lex = speedBlitzLexicon ?: return
        val next = com.competitivewords.core.engine.SpeedBlitzEngine.applyPlay(session, placements, lex)
        if (next === session) return
        if (sfxEnabled()) GameSoundEffects.playWordScored(next.currentStreak >= 3)
        _uiState.value = _uiState.value.copy(speedBlitzSession = next)
    }

    fun dumpSpeedBlitzRack() {
        val session = _uiState.value.speedBlitzSession ?: return
        val next = com.competitivewords.core.engine.SpeedBlitzEngine.dumpRack(session)
        if (next.isFinished && !session.isFinished) {
            val prog = storage.recordBlitzScore(next.score)
            _uiState.value = _uiState.value.copy(speedBlitzSession = next, dailyProgress = prog)
            recordAchievementProgress { it.copy(bestSpeedBlitzScore = maxOf(it.bestSpeedBlitzScore, next.score)) }
        } else {
            _uiState.value = _uiState.value.copy(speedBlitzSession = next)
        }
    }

    fun toggleSpeedBlitzPause() {
        val session = _uiState.value.speedBlitzSession ?: return
        _uiState.value = _uiState.value.copy(
            speedBlitzSession = com.competitivewords.core.engine.SpeedBlitzEngine.togglePause(session)
        )
    }

    // ---------- 6 Isolated Strategic Multiplayer & Bot Modes ----------

    fun setLobbyCoopTargetScore(target: Int) {
        _uiState.value = _uiState.value.copy(lobbyCoopTargetScore = target.coerceIn(150, 1200))
    }

    fun setLobbyThemeCategory(category: com.competitivewords.core.engine.ThemeModeEngine.ThemeCategory) {
        _uiState.value = _uiState.value.copy(
            lobbyThemeCategory = category,
            lobbySelectedCustomThemeId = null
        )
    }

    fun selectLobbyCustomTheme(customThemeId: String?) {
        _uiState.value = _uiState.value.copy(lobbySelectedCustomThemeId = customThemeId)
    }

    fun saveCustomThemeDictionary(
        name: String,
        rawWords: String,
        editingId: String? = null
    ): com.competitivewords.core.engine.ThemeModeEngine.CustomThemeDictionary? {
        val cleanName = com.competitivewords.core.engine.ThemeModeEngine.sanitizeCustomName(name)
        val parsed = com.competitivewords.core.engine.ThemeModeEngine.parseCustomWordInput(rawWords)
        if (cleanName.isBlank() || parsed.words.size < com.competitivewords.core.engine.ThemeModeEngine.MIN_CUSTOM_WORDS) {
            return null
        }
        val dict = com.competitivewords.core.engine.ThemeModeEngine.CustomThemeDictionary(
            id = editingId?.takeIf { it.isNotBlank() } ?: "ct_${java.util.UUID.randomUUID().toString().take(8)}",
            name = cleanName,
            words = parsed.words,
            updatedAtEpochMs = System.currentTimeMillis()
        )
        val updated = storage.saveCustomThemeDictionary(dict)
        _uiState.value = _uiState.value.copy(
            customThemeDictionaries = updated,
            lobbySelectedCustomThemeId = dict.id,
            statusMessage = res().getString(R.string.custom_theme_saved_toast, dict.name, dict.words.size)
        )
        syncCloudBackupNow(showStatus = false)
        return dict
    }

    fun deleteCustomThemeDictionary(id: String) {
        val updated = storage.deleteCustomThemeDictionary(id)
        val curSelected = _uiState.value.lobbySelectedCustomThemeId
        _uiState.value = _uiState.value.copy(
            customThemeDictionaries = updated,
            lobbySelectedCustomThemeId = if (curSelected == id) null else curSelected,
            statusMessage = res().getString(R.string.custom_theme_deleted_toast)
        )
        syncCloudBackupNow(showStatus = false)
    }

    fun setLobbyThemeRackSize(rackSize: Int) {
        _uiState.value = _uiState.value.copy(
            lobbyThemeRackSize = rackSize.coerceIn(
                com.competitivewords.core.engine.ThemeModeEngine.MIN_RACK_SIZE,
                com.competitivewords.core.engine.ThemeModeEngine.MAX_RACK_SIZE
            )
        )
    }

    fun startSpecialMode(
        modeKind: com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind,
        passAndPlay: Boolean = false,
        aiTier: Int = _uiState.value.quickPlaySettings.aiTier,
        coopTargetScore: Int = _uiState.value.lobbyCoopTargetScore,
        customSeats: List<PlayerSeat>? = null,
        themeCategory: com.competitivewords.core.engine.ThemeModeEngine.ThemeCategory = _uiState.value.lobbyThemeCategory,
        customTheme: com.competitivewords.core.engine.ThemeModeEngine.CustomThemeDictionary? =
            _uiState.value.customThemeDictionaries.firstOrNull { it.id == _uiState.value.lobbySelectedCustomThemeId },
        themeRackSize: Int = _uiState.value.lobbyThemeRackSize
    ) {
        val profile = _uiState.value.profile
        val seats = customSeats?.takeIf { it.size in 2..4 } ?: if (passAndPlay) {
            listOf(
                PlayerSeat(0, profile.publicKeyHex, profile.displayName, PlayerKind.HUMAN),
                PlayerSeat(1, "local-p2", "Player 2", PlayerKind.HUMAN)
            )
        } else {
            val botName = AppLocalization.computerSeatName(res(), aiTier)
            listOf(
                PlayerSeat(0, profile.publicKeyHex, profile.displayName, PlayerKind.HUMAN),
                PlayerSeat(1, "special-ai-$aiTier", botName, PlayerKind.AI, aiTier = aiTier.coerceIn(1, PlayerSeat.MAX_AI_LEVEL))
            )
        }
        val clampedThemeRack = themeRackSize.coerceIn(
            com.competitivewords.core.engine.ThemeModeEngine.MIN_RACK_SIZE,
            com.competitivewords.core.engine.ThemeModeEngine.MAX_RACK_SIZE
        )
        val activeCustomTheme = if (modeKind == com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.THEME_MODE) {
            customTheme
        } else null
        lastSpecialModeConfig = SpecialModeLaunchConfig(
            modeKind = modeKind,
            seats = seats,
            coopTargetScore = coopTargetScore,
            themeCategory = themeCategory,
            customTheme = activeCustomTheme,
            themeRackSize = clampedThemeRack
        )
        recordAchievementProgress { it.copy(specialModesPlayed = it.specialModesPlayed + modeKind.name) }
        val generation = specialModeGeneration.incrementAndGet()
        _uiState.value = _uiState.value.copy(specialModeBusy = true)
        viewModelScope.launch(Dispatchers.Default) {
            val (resolvedLang, refs, lex) = if (modeKind == com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.THEME_MODE) {
                if (activeCustomTheme != null) {
                    val themeLex = com.competitivewords.core.engine.ThemeModeEngine.buildThemeLexicon(activeCustomTheme)
                    val themeRef = LexiconRef(
                        id = "custom-theme-${activeCustomTheme.id}",
                        languageCode = "en",
                        displayName = "Theme: ${activeCustomTheme.name}",
                        sha256 = "custom-theme-${activeCustomTheme.id}-${activeCustomTheme.words.size}",
                        isUserImported = true
                    )
                    Triple("en", listOf(themeRef), themeLex)
                } else {
                    val themeLex = com.competitivewords.core.engine.ThemeModeEngine.buildThemeLexicon(themeCategory)
                    val themeRef = LexiconRef(
                        id = "theme-${themeCategory.name.lowercase()}",
                        languageCode = "en",
                        displayName = "Theme: ${themeCategory.name}",
                        sha256 = "theme-${themeCategory.name.lowercase()}-v1"
                    )
                    Triple("en", listOf(themeRef), themeLex)
                }
            } else {
                resolveSoloLanguageAndLexicon(modeKind.name)
            }
            val session = com.competitivewords.core.engine.SpecialModesEngine.createSession(
                modeKind = modeKind,
                seats = seats,
                languageCode = resolvedLang,
                lexiconRefs = refs,
                coopTargetScore = coopTargetScore,
                themeCategory = themeCategory,
                customTheme = activeCustomTheme,
                themeRackSize = clampedThemeRack
            )
            // Check the generation and commit lexicon + session together on the main thread, where
            // every generation bump happens, so a superseded launch can't leave its lexicon behind.
            withContext(Dispatchers.Main) {
                if (specialModeGeneration.get() != generation) return@withContext
                specialModeLexicon = lex
                _uiState.value = _uiState.value.copy(specialModeSession = session, specialModeBusy = false)
            }
        }
    }

    fun openSpecialModeSetup(
        kind: com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind?
    ) {
        specialModeGeneration.incrementAndGet()
        _uiState.value = _uiState.value.copy(
            specialModeSession = null,
            selectedSpecialModeSetupKind = kind,
            specialModeBusy = false
        )
    }

    fun exitSpecialModeToSetup() {
        specialModeGeneration.incrementAndGet()
        _uiState.value = _uiState.value.copy(
            specialModeSession = null,
            specialModeBusy = false
        )
    }

    // ---------- Leaving a game and coming back to it ----------

    /** What a set-aside In-Development game needs besides its session. */
    private val setAsideSpecialModeSetups =
        java.util.concurrent.ConcurrentHashMap<String, Pair<CompositeLexicon, SpecialModeLaunchConfig>>()

    private fun setAside(game: SetAsideGame) {
        _uiState.value = _uiState.value.let { state ->
            state.copy(setAsideGames = listOf(game) + state.setAsideGames.filterNot { it.sessionId == game.sessionId })
        }
    }

    /**
     * Leaves the Item Mode game on screen. A game on this phone, or one passed on by message, is set
     * aside for Home; a cloud game stays in its room; a live one is left, which the screen asks about first.
     */
    fun leaveItemModeGame() {
        val state = _uiState.value
        val session = state.itemModeSession
        exitItemModeSession()
        if (session != null && !session.isFinished && !state.isItemModeGameLive() &&
            state.itemModeConnectionMode != ConnectionMode.FIREBASE_CLOUD
        ) {
            setAside(SetAsideGame.ItemMode(session, state.itemModeConnectionMode, state.itemModeLocalSeatIndex))
        }
    }

    /** Leaves the Free-for-All on screen. A game against bots is set aside for Home, paused. */
    fun leaveFreeForAllGame() {
        val state = _uiState.value
        val session = state.freeForAllSession
        clearFreeForAllSession()
        if (session != null && !session.isFinished && !state.isFreeForAllGameLive()) {
            setAside(SetAsideGame.FreeForAll(session))
        }
    }

    /** Leaves the In-Development game on screen and sets it aside for Home. */
    fun leaveSpecialModeGame() {
        val state = _uiState.value
        val session = state.specialModeSession
        val lexicon = specialModeLexicon
        val config = lastSpecialModeConfig
        exitSpecialModeToSetup()
        if (session != null && !session.isFinished && lexicon != null && config != null) {
            setAsideSpecialModeSetups[session.sessionId] = lexicon to config
            setAside(SetAsideGame.SpecialMode(session, state.selectedSpecialModeSetupKind))
        }
    }

    /** Puts a set-aside game back on screen. Another open game of the same mode is set aside in its place. */
    fun resumeSetAsideGame(sessionId: String): Boolean {
        val game = _uiState.value.setAsideGames.firstOrNull { it.sessionId == sessionId } ?: return false
        when (game) {
            is SetAsideGame.ItemMode -> {
                if (_uiState.value.isItemModeGameLive()) return false
                leaveLiveLobbyForOwnGame()
                leaveItemModeGame()
                synchronized(itemStateLock) {
                    val restored = _uiState.value.copy(
                        itemModeConnectionMode = game.connectionMode,
                        itemModeLocalSeatIndex = game.localSeatIndex
                    )
                    // Players sharing this phone get the cover first: anyone could have opened the game.
                    val sharedPhone = game.connectionMode == ConnectionMode.PASS_AND_PLAY &&
                        game.session.isMultiHuman() &&
                        !game.session.isFrenzyActive &&
                        game.session.activeSeat().kind == PlayerKind.HUMAN
                    _uiState.value = restored.copy(
                        itemModeSession = game.session,
                        itemModeHandoffSeatName = if (sharedPhone) {
                            game.session.activeSeat().displayName
                        } else {
                            itemModeSharedPhoneHandoffName(restored, game.session)
                        }
                    )
                }
                schedulePendingItemModeAiTurnsIfNeeded()
            }
            is SetAsideGame.FreeForAll -> {
                if (_uiState.value.isFreeForAllGameLive()) return false
                leaveFreeForAllGame()
                synchronized(ffaStateLock) {
                    _uiState.value = _uiState.value.copy(freeForAllSession = game.session, freeForAllPaused = true)
                }
            }
            is SetAsideGame.SpecialMode -> {
                val (lexicon, config) = setAsideSpecialModeSetups.remove(sessionId) ?: return false
                leaveSpecialModeGame()
                specialModeLexicon = lexicon
                lastSpecialModeConfig = config
                _uiState.value = _uiState.value.copy(
                    specialModeSession = game.session,
                    selectedSpecialModeSetupKind = game.setupKind
                )
            }
        }
        _uiState.value = _uiState.value.let { state ->
            state.copy(setAsideGames = state.setAsideGames.filterNot { it.sessionId == sessionId })
        }
        return true
    }

    /** Clears a finished game left on the mode's screen, so choosing the mode for a new game opens its setup. */
    fun clearFinishedItemModeGame() {
        if (_uiState.value.itemModeSession?.isFinished == true) exitItemModeSession()
    }

    /** As [clearFinishedItemModeGame]. A room that is still open keeps its result, for the rematch. */
    fun clearFinishedFreeForAllGame() {
        val state = _uiState.value
        if (state.freeForAllSession?.isFinished == true && state.ffaOnlineRoom == null && !state.ffaSameRoom.isActive) {
            clearFreeForAllSession()
        }
    }

    /** As [clearFinishedItemModeGame]. A room that is still open keeps its result, for the rematch. */
    fun clearFinishedGrowingBoardGame() {
        val state = _uiState.value
        if (state.growingBoardSession?.isFinished == true &&
            state.growingHardOnlineRoom == null && !state.growingHardSameRoom.isActive
        ) {
            clearGrowingBoardSession()
        }
    }

    /** Opens Duplicate: the unfinished match if there is one, otherwise a new match. */
    fun openDuplicate(aiTier: Int) {
        if (!_uiState.value.hasDuplicateToContinue()) startDuplicateMatch(aiTier)
    }

    /** Opens Clear the Bag: the unfinished bag if there is one, otherwise a new bag. */
    fun openClearBagSolitaire() {
        if (!_uiState.value.hasClearBagToContinue()) startClearBagSolitaire()
    }

    /** Opens Speed Blitz: the unfinished round, paused, if there is one, otherwise a new round. */
    fun openSpeedBlitz() {
        if (!_uiState.value.hasSpeedBlitzToContinue()) {
            startSpeedBlitz()
        } else if (_uiState.value.speedBlitzSession?.isPaused == false) {
            toggleSpeedBlitzPause()
        }
    }

    fun startSpecialModeWithRoster(
        modeKind: com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind,
        passAndPlay: Boolean,
        botCount: Int,
        aiTier: Int,
        coopTargetScore: Int = _uiState.value.lobbyCoopTargetScore,
        themeCategory: com.competitivewords.core.engine.ThemeModeEngine.ThemeCategory = _uiState.value.lobbyThemeCategory,
        customTheme: com.competitivewords.core.engine.ThemeModeEngine.CustomThemeDictionary? =
            _uiState.value.customThemeDictionaries.firstOrNull { it.id == _uiState.value.lobbySelectedCustomThemeId },
        themeRackSize: Int = _uiState.value.lobbyThemeRackSize
    ) {
        val profile = _uiState.value.profile
        val clampedBots = if (modeKind == com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.COOP_CROSSWORD) 1 else botCount.coerceIn(1, 3)
        val seats = if (passAndPlay) {
            val totalHumans = if (modeKind == com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.COOP_CROSSWORD) 2 else (clampedBots + 1).coerceIn(2, 4)
            buildList {
                add(PlayerSeat(0, profile.publicKeyHex, profile.displayName, PlayerKind.HUMAN))
                for (i in 1 until totalHumans) {
                    add(PlayerSeat(i, "local-p${i + 1}", "Player ${i + 1}", PlayerKind.HUMAN))
                }
            }
        } else {
            val botLabel = AppLocalization.computerSeatName(res(), aiTier)
            buildList {
                add(PlayerSeat(0, profile.publicKeyHex, profile.displayName, PlayerKind.HUMAN))
                for (i in 1..clampedBots) {
                    val name = if (clampedBots == 1) botLabel else "$botLabel #$i"
                    add(PlayerSeat(i, "special-ai-$aiTier-$i", name, PlayerKind.AI, aiTier = aiTier.coerceIn(1, PlayerSeat.MAX_AI_LEVEL)))
                }
            }
        }
        startSpecialMode(
            modeKind = modeKind,
            passAndPlay = passAndPlay,
            aiTier = aiTier,
            coopTargetScore = coopTargetScore,
            customSeats = seats,
            themeCategory = themeCategory,
            customTheme = customTheme,
            themeRackSize = themeRackSize
        )
    }

    fun startSpecialModeFromLobby(passAndPlay: Boolean, botCount: Int, aiTier: Int) {
        val kind = _uiState.value.lobbyGameVariant.toSpecialModeKindOrNull() ?: return
        _uiState.value = _uiState.value.copy(selectedSpecialModeSetupKind = null)
        val selectedCustom = _uiState.value.customThemeDictionaries.firstOrNull {
            it.id == _uiState.value.lobbySelectedCustomThemeId
        }
        startSpecialModeWithRoster(
            modeKind = kind,
            passAndPlay = passAndPlay,
            botCount = botCount,
            aiTier = aiTier,
            coopTargetScore = _uiState.value.lobbyCoopTargetScore,
            themeCategory = _uiState.value.lobbyThemeCategory,
            customTheme = selectedCustom,
            themeRackSize = _uiState.value.lobbyThemeRackSize
        )
    }

    /** Bumped whenever the special-mode game is replaced or left, so in-flight work can tell it's stale. */
    private val specialModeGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    fun restartSpecialMode() {
        val cfg = lastSpecialModeConfig ?: return
        startSpecialMode(
            modeKind = cfg.modeKind,
            customSeats = cfg.seats,
            coopTargetScore = cfg.coopTargetScore,
            themeCategory = cfg.themeCategory,
            customTheme = cfg.customTheme,
            themeRackSize = cfg.themeRackSize
        )
    }

    fun previewSpecialModePlay(placements: List<TilePlacementInput>): MatchEngine.MovePreviewResult? {
        val session = _uiState.value.specialModeSession ?: return null
        val lex = specialModeLexicon ?: return null
        return com.competitivewords.core.engine.SpecialModesEngine.previewPlay(session, placements, lex)
    }

    fun playSpecialMode(placements: List<TilePlacementInput>) {
        val session = _uiState.value.specialModeSession ?: return
        val lex = specialModeLexicon ?: return
        val next = com.competitivewords.core.engine.SpecialModesEngine.applyPlay(session, placements, lex)
        if (next === session) return
        val localSeatIdx = next.matchState.seats.firstOrNull { it.playerId == _uiState.value.profile.publicKeyHex }?.seatIndex ?: 0
        val prevBombsDefused = session.bombsDefusedBySeat[localSeatIdx] ?: 0
        val nextBombsDefused = next.bombsDefusedBySeat[localSeatIdx] ?: 0
        val bombsDelta = (nextBombsDefused - prevBombsDefused).coerceAtLeast(0)
        val clusterSize = if (next.modeKind == com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.TERRITORY) {
            next.largestClusterFor(localSeatIdx)
        } else 0
        if (bombsDelta > 0 || clusterSize > 0) {
            recordAchievementProgress { s ->
                s.copy(
                    bombsDefusedTotal = s.bombsDefusedTotal + bombsDelta,
                    bestTerritoryCluster = maxOf(s.bestTerritoryCluster, clusterSize)
                )
            }
        }
        if (sfxEnabled()) GameSoundEffects.playWordScored(next.isFinished)
        handleSpecialModeStateUpdate(next, wasFinished = session.isFinished)
    }

    fun passSpecialModeTurn() {
        val session = _uiState.value.specialModeSession ?: return
        val next = com.competitivewords.core.engine.SpecialModesEngine.applyPass(session)
        handleSpecialModeStateUpdate(next, wasFinished = session.isFinished)
    }

    fun swapSpecialModeTiles(tileIds: List<Int>) {
        val session = _uiState.value.specialModeSession ?: return
        val next = com.competitivewords.core.engine.SpecialModesEngine.applySwap(session, tileIds)
        if (next === session) return
        if (sfxEnabled()) GameSoundEffects.playTileTap()
        handleSpecialModeStateUpdate(next, wasFinished = session.isFinished)
    }

    fun pickSpecialModeDraftTile(tileId: Int) {
        val session = _uiState.value.specialModeSession ?: return
        val next = com.competitivewords.core.engine.SpecialModesEngine.pickDraftTile(session, tileId)
        if (sfxEnabled()) GameSoundEffects.playTileTap()
        handleSpecialModeStateUpdate(next, wasFinished = session.isFinished)
    }

    fun autoPickSpecialModeDraft() {
        val session = _uiState.value.specialModeSession ?: return
        val next = com.competitivewords.core.engine.SpecialModesEngine.autoPickRemainingDraft(session)
        handleSpecialModeStateUpdate(next, wasFinished = session.isFinished)
    }

    fun giftSpecialModeTile(tileId: Int) {
        val session = _uiState.value.specialModeSession ?: return
        val next = com.competitivewords.core.engine.SpecialModesEngine.giftTileToPartner(session, tileId)
        if (next !== session) {
            recordAchievementProgress { it.copy(coopTilesGifted = it.coopTilesGifted + 1) }
        }
        if (sfxEnabled()) GameSoundEffects.playTileTap()
        handleSpecialModeStateUpdate(next, wasFinished = session.isFinished)
    }

    fun runSpecialModeAiTurn() {
        val session = _uiState.value.specialModeSession ?: return
        val lex = specialModeLexicon ?: return
        if (_uiState.value.specialModeBusy || session.isFinished) return
        val generation = specialModeGeneration.get()
        _uiState.value = _uiState.value.copy(specialModeBusy = true)
        viewModelScope.launch(Dispatchers.Default) {
            val next = com.competitivewords.core.engine.SpecialModesEngine.applyAiTurn(session, lex)
            // Restart or exit happened while the AI was thinking: this result belongs to the old game.
            // Check and apply on the main thread so no generation bump can slip in between.
            withContext(Dispatchers.Main) {
                if (specialModeGeneration.get() != generation) return@withContext
                handleSpecialModeStateUpdate(next, wasFinished = session.isFinished)
            }
        }
    }

    private fun handleSpecialModeStateUpdate(
        next: com.competitivewords.core.engine.SpecialModesEngine.SpecialModeSession,
        wasFinished: Boolean
    ) {
        if (next.isFinished && !wasFinished) {
            val ms = next.matchState
            val bestPlay = ms.turnHistory.flatMap { it.formedWords }.maxByOrNull { it.score }
            val entry = MatchHistoryEntry(
                matchId = next.sessionId,
                rulesetName = ms.ruleset.name,
                boardSizeLabel = "${ms.board.width}×${ms.board.height}",
                topologyLabel = ms.board.topology.label,
                completedEpochMs = System.currentTimeMillis(),
                playerNamesBySeat = ms.seats.associate { it.seatIndex to it.displayName },
                playerIdsBySeat = ms.seats.associate { it.seatIndex to it.playerId },
                finalScores = ms.scores,
                highestWord = bestPlay?.word ?: "—",
                highestWordScore = bestPlay?.score ?: 0,
                totalTurns = ms.turnNumber,
                endReason = ms.endReason ?: "Finished",
                finalBoard = ms.board,
                // Plays and non-plays are stored apart; the export merges them so each turn appears once.
                playTurnRecords = ms.turnHistory.filter { it.action is com.competitivewords.core.model.TurnAction.PlayWords },
                nonPlayTurnRecords = ms.turnHistory.filter { it.action !is com.competitivewords.core.model.TurnAction.PlayWords },
                removedTiles = ms.removedTiles,
                rulesetSnapshot = ms.ruleset,
                seatsSnapshot = ms.seats,
                teamWon = next.teamResult()
            )
            val updatedHistory = storage.saveMatchHistoryEntry(entry)
            _uiState.value = _uiState.value.copy(
                specialModeSession = next,
                specialModeBusy = false,
                matchHistory = updatedHistory
            )
            val localSeat = ms.seats.firstOrNull { it.playerId == _uiState.value.profile.publicKeyHex } ?: ms.seats.firstOrNull()
            if (localSeat != null) {
                val myScore = ms.scores[localSeat.seatIndex] ?: 0
                val topScore = ms.scores.values.maxOrNull() ?: myScore
                val won = localSeat.seatIndex !in ms.resignedSeats && myScore >= topScore
                val cluster = if (next.modeKind == com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.TERRITORY) {
                    next.largestClusterFor(localSeat.seatIndex)
                } else 0
                recordAchievementProgress { s ->
                    when (next.modeKind) {
                        com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.TERRITORY -> s.copy(
                            specialModesPlayed = s.specialModesPlayed + next.modeKind.name,
                            territoryWins = s.territoryWins + if (won) 1 else 0,
                            bestTerritoryCluster = maxOf(s.bestTerritoryCluster, cluster)
                        )
                        com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.DRAFT -> s.copy(
                            specialModesPlayed = s.specialModesPlayed + next.modeKind.name,
                            draftWins = s.draftWins + if (won) 1 else 0
                        )
                        com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.BOMB_SQUARES -> s.copy(
                            specialModesPlayed = s.specialModesPlayed + next.modeKind.name,
                            bombWins = s.bombWins + if (won) 1 else 0
                        )
                        com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.COOP_CROSSWORD -> s.copy(
                            specialModesPlayed = s.specialModesPlayed + next.modeKind.name,
                            coopVictories = s.coopVictories + if (next.coopVictory) 1 else 0
                        )
                        com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.KING_OF_THE_HILL -> s.copy(
                            specialModesPlayed = s.specialModesPlayed + next.modeKind.name,
                            kothWins = s.kothWins + if (won) 1 else 0
                        )
                        com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind.THEME_MODE -> s.copy(
                            specialModesPlayed = s.specialModesPlayed + next.modeKind.name
                        )
                    }
                }
            }
            syncCloudBackupNow(showStatus = false)
        } else {
            _uiState.value = _uiState.value.copy(specialModeSession = next, specialModeBusy = false)
        }
    }

    // ---------- SMS / MMS / RCS Turn-by-Turn Multiplayer ----------

    fun setAutoImportMessageTurns(enabled: Boolean) {
        updateNetworkSettings(_uiState.value.networkSettings.copy(autoImportMessageTurns = enabled))
    }

    fun setUseWebRedirectLinks(enabled: Boolean) {
        updateNetworkSettings(_uiState.value.networkSettings.copy(useWebRedirectLinks = enabled))
    }

    fun exportActiveMatchMessageTurn(
        linkFormat: com.competitivewords.core.util.ShareLinkFormat = _uiState.value.networkSettings.shareLinkFormat()
    ): Pair<String, String>? {
        return synchronized(hostStateLock) {
            val match = _uiState.value.activeMatch ?: return@synchronized null
            val bag = localBagTiles.toList().ifEmpty {
                FirebaseSessionCoordinator.reconstructUnseenBagTiles(match)
            }
            val encoded = turnTransferCoordinator.encodeMessageTurn(match, bag, linkFormat) ?: return@synchronized null
            lastHandledTurnCode = encoded.code
            encoded.code to encoded.shareBody
        }
    }

    /**
     * Runs an import and returns what it opened. When it fails, [onFailed] gets the reason the import
     * posted, or a general one, so that the screen can say something.
     */
    fun <T : Any> importOrExplain(onFailed: (String) -> Unit, import: () -> T?): T? {
        val earlier = _uiState.value.statusMessage
        _uiState.value = _uiState.value.copy(statusMessage = null)
        val opened = import()
        val posted = _uiState.value.statusMessage
        if (opened == null) onFailed(posted ?: res().getString(R.string.link_open_failed))
        if (posted == null) _uiState.value = _uiState.value.copy(statusMessage = earlier)
        return opened
    }

    /** Imports a turn code and returns the route of the game it belongs to, or null when it can't be used. */
    fun importMessageTurnRoute(rawCodeOrLink: String): String? {
        val route = when {
            ItemModeSessionCodec.isItemTurnCode(rawCodeOrLink) -> "item_mode"
            GrowingBoardSessionCodec.isGrowingBoardTurnCode(rawCodeOrLink) -> "growing_board"
            else -> "match"
        }
        return route.takeIf { importMessageTurn(rawCodeOrLink) }
    }

    fun importMessageTurn(rawCodeOrLink: String, targetMode: ConnectionMode = ConnectionMode.SMS_MMS_RCS): Boolean {
        if (com.competitivewords.core.util.MessageTurnCodec.isLegacyCode(rawCodeOrLink)) {
            postStatus("This turn link uses an older unsupported format (CWT1/CWT2). Ask your opponent to share a fresh turn link from the latest version.")
            return false
        }
        if (ItemModeSessionCodec.isItemTurnCode(rawCodeOrLink)) {
            return importItemModeTurnCode(rawCodeOrLink, targetMode)
        }
        if (GrowingBoardSessionCodec.isGrowingBoardTurnCode(rawCodeOrLink)) {
            return importGrowingBoardTurnCode(rawCodeOrLink, targetMode)
        }
        val (extracted, decoded) = turnTransferCoordinator.decodeMessageTurn(rawCodeOrLink) ?: return false
        if (extracted != null) {
            lastHandledTurnCode = extracted
        }
        return applyDecodedTurnPacket(decoded, targetMode)
    }

    // ---------- Mid-Match Sync Method Switching (Live P2P <-> USB <-> LAN <-> Cloud <-> Offline) ----------

    private fun broadcastLiveTurnStateSync() {
        val relay = liveTurnRelayTransport ?: return
        val match = _uiState.value.activeMatch ?: return
        val exported = exportActiveMatchMessageTurn() ?: return
        relay.broadcast(
            com.competitivewords.core.protocol.PeerMessage.TurnStateSync(
                matchId = match.matchId,
                turnNumber = match.turnNumber,
                encodedTurnCode = exported.first
            )
        )
    }

    fun switchActiveMatchSyncMode(targetMode: ConnectionMode) {
        _uiState.value = _uiState.value.copy(
            connectionMode = targetMode,
            statusMessage = res().getString(
                R.string.sync_method_switched_status,
                AppLocalization.connectionModeLabel(res(), targetMode)
            )
        )
        when (targetMode) {
            ConnectionMode.LOCAL_WEB_HOST -> {
                if (!_uiState.value.webHostRunning) {
                    startLocalWebHost()
                }
            }
            else -> Unit
        }
    }

    /** A local match waiting in a cloud room for its other players; the room can only start once they join. */
    private data class PromotedMatch(val roomId: String, val matchId: String, val mySeatIndex: Int)

    @Volatile
    private var promotedMatch: PromotedMatch? = null

    fun promoteActiveMatchToFirebaseCloud() {
        if (!firebaseCoordinator.isEnabled) {
            postStatus(res().getString(R.string.sync_cloud_signin_required))
            return
        }
        val state = _uiState.value
        val match = state.activeMatch ?: return
        val humans = match.seats.count { it.kind == PlayerKind.HUMAN }
        if (humans < 2) {
            postStatus(res().getString(R.string.lobby_remote_min_humans_warning))
            return
        }
        if (liveSessionFor(match) != null) {
            // Each phone knows only its own tiles in a live match, so there is no whole game to move.
            postStatus(res().getString(R.string.sync_live_cannot_move))
            return
        }
        val mySeat = match.seats.firstOrNull { matchesLocalPlayerId(it.playerId, state.profile.publicKeyHex) }
            ?.seatIndex ?: visibleLocalSeatIndex(match)
        _uiState.value = state.copy(firebaseBusy = true, firebaseError = null)
        viewModelScope.launch {
            val created = firebaseCoordinator.createRoom(
                hostDisplayName = state.profile.displayName,
                hostPeerId = state.profile.publicKeyHex,
                ruleset = match.ruleset,
                maxPlayers = humans.coerceIn(2, 4)
            )
            created.onSuccess { room ->
                promotedMatch = PromotedMatch(room.id, match.matchId, mySeat)
                synchronized(hostStateLock) {
                    val current = _uiState.value.activeMatch
                    if (current?.matchId == match.matchId) {
                        val seated = current.copy(
                            seats = FirebaseSessionCoordinator.bindSeatsToMembers(
                                current.seats, mySeat, state.profile.publicKeyHex, room.members
                            )
                        )
                        _uiState.value = _uiState.value.copy(activeMatch = seated)
                        persistCurrentMatch(seated)
                    }
                }
                _uiState.value = _uiState.value.copy(
                    connectionMode = ConnectionMode.FIREBASE_CLOUD,
                    activeFirebaseRoom = room,
                    roomCode = room.roomCode,
                    firebaseBusy = false,
                    firebaseError = null,
                    statusMessage = res().getString(R.string.sync_cloud_migrated_status, room.roomCode)
                )
                attachAsyncCloudObservers(room.id)
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    firebaseBusy = false,
                    firebaseError = err.localizedMessage ?: "Cloud sync failed."
                )
            }
        }
    }

    /** True while [match] is in a cloud room that is still waiting for its other players. */
    private fun isAwaitingCloudPlayers(match: MatchState): Boolean = promotedMatch?.matchId == match.matchId

    private fun startPromotedMatchIfEveryoneJoined(room: MultiplayerRoomDoc) {
        val promoted = promotedMatch?.takeIf { it.roomId == room.id } ?: return
        if (room.status != RoomStatus.WAITING || room.members.size < room.maxPlayers) return
        // Cleared first: starting the room reports another room update.
        promotedMatch = null
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { storage.loadInProgressMatch(promoted.matchId) }
            val state = _uiState.value.activeMatch?.takeIf { it.matchId == promoted.matchId } ?: saved?.state
            if (state == null) return@launch
            firebaseCoordinator.startRoomMatch(room, state.matchId, state.ruleset).onSuccess {
                synchronized(hostStateLock) {
                    // Moves made while the room was starting count too.
                    val onScreen = _uiState.value.activeMatch?.takeIf { it.matchId == promoted.matchId }
                    val latest = onScreen ?: state
                    val seated = latest.copy(
                        seats = FirebaseSessionCoordinator.bindSeatsToMembers(
                            latest.seats, promoted.mySeatIndex, _uiState.value.profile.publicKeyHex, room.members
                        )
                    )
                    val liveRoom = room.copy(status = RoomStatus.IN_PROGRESS, matchId = seated.matchId)
                    if (onScreen != null) {
                        _uiState.value = _uiState.value.copy(activeMatch = seated, activeFirebaseRoom = liveRoom)
                    }
                    firebaseCoordinator.publishCloudMatchState(
                        room = liveRoom,
                        state = seated,
                        remainingBagTiles = if (onScreen != null) localBagTiles.toList() else saved?.remainingBagTiles.orEmpty(),
                        initialBagTiles = if (onScreen != null) currentMatchInitialBag else saved?.initialBagTiles.orEmpty()
                    )
                    // The room has the game now. Left here, this phone's copy would open without the room.
                    removeSavedMatchSlot(seated.matchId)
                }
            }.onFailure { err ->
                // Kept, so the next room update tries again.
                promotedMatch = promoted
                _uiState.value = _uiState.value.copy(firebaseError = err.localizedMessage ?: "Cloud sync failed.")
            }
        }
    }

    fun joinFirebaseCloudRoomMidMatch(rawCode: String) {
        if (!firebaseCoordinator.isEnabled) {
            postStatus(res().getString(R.string.sync_cloud_signin_required))
            return
        }
        val clean = rawCode.trim().uppercase()
        if (clean.length < 4) return
        val state = _uiState.value
        _uiState.value = state.copy(firebaseBusy = true, firebaseError = null)
        viewModelScope.launch {
            val joined = firebaseCoordinator.joinRoomByCode(
                rawCode = clean,
                displayName = state.profile.displayName,
                peerId = state.profile.publicKeyHex
            )
            joined.onSuccess { room ->
                val loaded = firebaseCoordinator.loadRoomAndSnapshot(room.id)
                loaded.onSuccess { (freshRoom, snapshot) ->
                    if (snapshot != null) {
                        applyAsyncCloudRoomAndSnapshot(freshRoom, snapshot)
                    } else {
                        _uiState.value = _uiState.value.copy(
                            connectionMode = ConnectionMode.FIREBASE_CLOUD,
                            activeFirebaseRoom = freshRoom,
                            roomCode = freshRoom.roomCode
                        )
                    }
                    attachAsyncCloudObservers(freshRoom.id)
                    _uiState.value = _uiState.value.copy(
                        firebaseBusy = false,
                        firebaseError = null,
                        statusMessage = res().getString(R.string.sync_cloud_joined_status, freshRoom.roomCode)
                    )
                }.onFailure { err ->
                    _uiState.value = _uiState.value.copy(
                        firebaseBusy = false,
                        firebaseError = err.localizedMessage
                    )
                }
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    firebaseBusy = false,
                    firebaseError = err.localizedMessage ?: "Could not join cloud room."
                )
            }
        }
    }

    // ---------- NFC, QR, USB, UHF & Narrowband Voice Joining / Turn Transfer ----------

    fun setUhfBand(band: com.competitivewords.core.util.UhfAcousticModem.UhfBand) {
        _uiState.value = _uiState.value.copy(uhfBand = band)
    }

    fun exportActiveMatchUhfBytes(): ByteArray? {
        return synchronized(hostStateLock) {
            val match = _uiState.value.activeMatch ?: return@synchronized null
            val bag = localBagTiles.toList().ifEmpty {
                FirebaseSessionCoordinator.reconstructUnseenBagTiles(match)
            }
            turnTransferCoordinator.encodeUhfTurnBytes(match, bag)
        }
    }

    fun importUhfTurnBytes(bytes: ByteArray): Boolean {
        if (importItemModeUhfBytes(bytes)) return true
        if (importGrowingBoardUhfBytes(bytes)) return true
        val decoded = turnTransferCoordinator.decodeUhfTurnBytes(bytes) ?: return false
        return applyDecodedTurnPacket(decoded, ConnectionMode.UHF_RADIO)
    }

    /** With [newRoom], the invite is to the lobby on screen, not to a match that happens to be loaded behind it. */
    fun buildJoinInviteForCurrentLobby(newRoom: Boolean = false): com.competitivewords.core.util.JoinInviteCodec.JoinInvite {
        val st = _uiState.value
        val baseWebUrl = st.webHostUrls.firstOrNull()
        val inviteWebUrl = if (!baseWebUrl.isNullOrBlank() && st.webHostRequirePin && st.webHostJoinPin.isNotBlank()) {
            "$baseWebUrl/?pin=${st.webHostJoinPin}"
        } else {
            baseWebUrl
        }
        return turnTransferCoordinator.buildJoinInvite(
            connectionMode = st.connectionMode,
            hostDisplayName = st.profile.displayName,
            activeRuleset = st.activeRuleset,
            activeFirebaseRoomCode = st.activeFirebaseRoom?.roomCode,
            webrtcRoomCode = st.roomCode,
            webHostUrl = inviteWebUrl,
            usbDirectIp = st.usbDirectIp,
            detectedUsbIp = usbDirectTransport?.detectUsbInterfaceIp(),
            activeLanHostPort = activeLanHostPort,
            uhfBand = st.uhfBand,
            activeMatchId = st.activeMatch?.matchId?.takeUnless { newRoom }
        )
    }

    /**
     * Parses any incoming NFC/UHF/deep-link payload (`CWJ2:`, `CWIM1:`, `CWGB1:`, `CWT3:`, `CW2:`,
     * `CWR2:`, or `competitivewords://...`), applies it to app state, and returns the
     * target NavHost route (`"match"`, `"item_mode"`, `"growing_board"`, `"lobby"`, `"ruleset"`, `"finished/<id>"`), or `null` if invalid.
     */
    fun applyJoinInvitePayload(rawPayload: String, viaUhf: Boolean = false): String? {
        return when (val parsed = turnTransferCoordinator.classifyIncomingPayload(rawPayload, viaUhf)) {
            is TurnTransferCoordinator.ParsedTransferPayload.ItemModeTurnPacket ->
                if (importItemModeTurnCode(parsed.rawText, targetMode = parsed.targetMode)) "item_mode" else null
            is TurnTransferCoordinator.ParsedTransferPayload.GrowingBoardTurnPacket ->
                if (importGrowingBoardTurnCode(parsed.rawText, targetMode = parsed.targetMode)) "growing_board" else null
            is TurnTransferCoordinator.ParsedTransferPayload.TurnPacket ->
                if (importMessageTurn(parsed.rawText, targetMode = parsed.targetMode)) "match" else null
            is TurnTransferCoordinator.ParsedTransferPayload.JoinInvitePacket ->
                applyJoinInvite(parsed.invite)
            is TurnTransferCoordinator.ParsedTransferPayload.SharedReplay ->
                importSharedReplay(parsed.rawText)?.let { "finished/$it" }
            is TurnTransferCoordinator.ParsedTransferPayload.SharedRuleset ->
                if (importRulesetFromDeepLink(parsed.rawText)) "ruleset" else null
            null -> null
        }
    }

    /** True when [rawPayload] is an invite to a Cloud room, which needs a signed-in account to join. */
    fun isCloudRoomInvite(rawPayload: String): Boolean {
        val parsed = runCatching { turnTransferCoordinator.classifyIncomingPayload(rawPayload, false) }.getOrNull()
        val invite = (parsed as? TurnTransferCoordinator.ParsedTransferPayload.JoinInvitePacket)?.invite ?: return false
        return invite.channel == com.competitivewords.core.util.JoinInviteCodec.JoinChannel.FIREBASE_CLOUD &&
            invite.roomCode.isNotBlank() && invite.turnCode.isBlank()
    }

    /** The host's name from a Cloud invite, for asking a guest to sign in and join. */
    fun cloudInviteHostName(rawPayload: String): String {
        val parsed = runCatching { turnTransferCoordinator.classifyIncomingPayload(rawPayload, false) }.getOrNull()
        val name = (parsed as? TurnTransferCoordinator.ParsedTransferPayload.JoinInvitePacket)?.invite?.hostName.orEmpty()
        return name.ifBlank { res().getString(R.string.label_player_default) }
    }

    fun applyJoinInvite(invite: com.competitivewords.core.util.JoinInviteCodec.JoinInvite): String? {
        // Hydrate shared ruleset if attached
        if (invite.rulesetCode.isNotBlank()) {
            try { importRulesetFromDeepLink(invite.rulesetCode) } catch (_: Throwable) {}
        }
        // Apply UHF band preference if valid
        com.competitivewords.core.util.UhfAcousticModem.UhfBand.entries
            .getOrNull(invite.uhfBandOrdinal)
            ?.let { setUhfBand(it) }

        // If an active turn code was bundled, load straight into match
        if (invite.turnCode.isNotBlank()) {
            val targetMode = if (invite.channel == com.competitivewords.core.util.JoinInviteCodec.JoinChannel.UHF_RADIO) {
                ConnectionMode.UHF_RADIO
            } else {
                ConnectionMode.SMS_MMS_RCS
            }
            if (importMessageTurn(invite.turnCode, targetMode = targetMode)) {
                return "match"
            }
        }

        val hostLabel = invite.hostName.ifBlank { res().getString(R.string.label_player_default) }
        // The invite names the match it belongs to. Any other unfinished game stays as it is, saved, and
        // the invite opens the waiting room. A match that is saved but not open is opened first.
        if (invite.sessionId.isNotBlank() && _uiState.value.activeMatch?.matchId != invite.sessionId) {
            resumeSavedMatch(invite.sessionId)
        }
        val inActiveMatch = _uiState.value.activeMatch?.let { match ->
            match.matchId == invite.sessionId &&
                match.status != MatchStatus.FINISHED && match.seats.count { it.kind == PlayerKind.HUMAN } > 1
        } == true
        val targetRoute = if (inActiveMatch) "match" else "lobby"
        when (invite.channel) {
            com.competitivewords.core.util.JoinInviteCodec.JoinChannel.FIREBASE_CLOUD -> {
                if (!cloudAccountAvailable) {
                    postStatus(res().getString(R.string.cloud_invite_unavailable))
                } else if (inActiveMatch && invite.roomCode.isNotBlank()) {
                    joinFirebaseCloudRoomMidMatch(invite.roomCode)
                } else {
                    setConnectionMode(ConnectionMode.FIREBASE_CLOUD)
                    if (invite.roomCode.isNotBlank()) {
                        joinFirebaseRoomByCode(invite.roomCode)
                    }
                    postStatus(res().getString(R.string.nfc_uhf_joined_invite_status, hostLabel))
                }
                return targetRoute
            }
            com.competitivewords.core.util.JoinInviteCodec.JoinChannel.INTERNET_WEBRTC -> {
                setConnectionMode(ConnectionMode.INTERNET_WEBRTC)
                if (invite.roomCode.isNotBlank()) {
                    joinInternetRoomCode(invite.roomCode, forActiveMatch = inActiveMatch)
                }
                postStatus(res().getString(R.string.nfc_uhf_joined_invite_status, hostLabel))
                return targetRoute
            }
            com.competitivewords.core.util.JoinInviteCodec.JoinChannel.LAN_WIFI -> {
                setConnectionMode(ConnectionMode.LAN_WIFI)
                if (invite.lanHost.isNotBlank() && invite.lanPort > 0) {
                    connectToLanHost(invite.lanHost, invite.lanPort, forActiveMatch = inActiveMatch)
                }
                postStatus(res().getString(R.string.nfc_uhf_joined_invite_status, hostLabel))
                return targetRoute
            }
            com.competitivewords.core.util.JoinInviteCodec.JoinChannel.LOCAL_WEB_HOST -> {
                setConnectionMode(ConnectionMode.LOCAL_WEB_HOST)
                postStatus(
                    if (invite.webUrl.isNotBlank()) {
                        res().getString(R.string.nfc_uhf_web_url_status, invite.webUrl)
                    } else {
                        res().getString(R.string.nfc_uhf_joined_invite_status, hostLabel)
                    }
                )
                return targetRoute
            }
            com.competitivewords.core.util.JoinInviteCodec.JoinChannel.SMS_MMS_RCS -> {
                setConnectionMode(ConnectionMode.SMS_MMS_RCS)
                postStatus(res().getString(R.string.nfc_uhf_joined_invite_status, hostLabel))
                return targetRoute
            }
            com.competitivewords.core.util.JoinInviteCodec.JoinChannel.UHF_RADIO -> {
                setConnectionMode(ConnectionMode.UHF_RADIO)
                postStatus(res().getString(R.string.nfc_uhf_joined_invite_status, hostLabel))
                return targetRoute
            }
            com.competitivewords.core.util.JoinInviteCodec.JoinChannel.USB_DIRECT -> {
                setConnectionMode(ConnectionMode.USB_DIRECT)
                if (invite.lanHost.isNotBlank()) {
                    val port = invite.lanPort.takeIf { it > 0 }
                        ?: com.competitivewords.app.network.UsbDirectTransport.DEFAULT_USB_TCP_PORT
                    joinUsbDirectHost(invite.lanHost, port, forActiveMatch = inActiveMatch)
                }
                postStatus(res().getString(R.string.nfc_uhf_joined_invite_status, hostLabel))
                return targetRoute
            }
            com.competitivewords.core.util.JoinInviteCodec.JoinChannel.QR_CODE -> {
                setConnectionMode(ConnectionMode.SMS_MMS_RCS)
                postStatus(res().getString(R.string.nfc_uhf_joined_invite_status, hostLabel))
                return targetRoute
            }
        }
    }

    private val highestImportedTurnNumberByMatch = ConcurrentHashMap<String, Int>()

    private fun applyDecodedTurnPacket(
        decoded: com.competitivewords.core.util.MessageTurnCodec.DecodedTurn,
        targetMode: ConnectionMode,
        autoImported: Boolean = false
    ): Boolean {
        synchronized(hostStateLock) {
            // Compare against this match's latest local progress: the active match if it is the same
            // one, otherwise its saved copy (moves made after an import are not in the import floor).
            val active = _uiState.value.activeMatch
            val localProgress = if (active?.matchId == decoded.state.matchId) {
                active
            } else {
                storage.loadInProgressMatch(decoded.state.matchId)?.state
            }
            val validation = turnTransferCoordinator.validateIncomingTurnPacket(
                incoming = decoded.state,
                activeMatch = localProgress,
                highestImportedTurnNumber = highestImportedTurnNumberByMatch[decoded.state.matchId]
            )
            if (validation is TurnTransferCoordinator.TurnImportValidationResult.Rejected) {
                if (!autoImported) {
                    postStatus(validation.reason)
                }
                return false
            }

            val installed = _uiState.value.installedLexicons
            val langCodes = decoded.state.ruleset.languageCodes
            val matchingRefs = langCodes.flatMap { code ->
                installed.filter { it.languageCode.equals(code, ignoreCase = true) }
            }.distinctBy { it.id }.ifEmpty { installed.take(1) }

            val hydratedRuleset = decoded.state.ruleset.copy(lexiconRefs = matchingRefs)
            // Resuming or transferring a match via NFC, UHF, Narrowband, QR, or SMS/MMS/RCS always freezes Elo (No Elo).
            val hydratedState = decoded.state.copy(
                ruleset = hydratedRuleset,
                eloFrozen = true,
                eloFreezeReason = decoded.state.eloFreezeReason ?: "Resumed/transferred offline (No Elo)"
            )
            val lex = lexiconRepo.buildCompositeLexicon(
                lexiconIds = matchingRefs.map { it.id },
                splitDigraphs = hydratedRuleset.splitDigraphsInMixedLanguage && hydratedRuleset.languageCodes.size > 1,
                overrides = hydratedRuleset.wordOverrides
            )
            activeLexicon = lex
            activeDailyIsoDate = null
            recentCommentaryIds.clear()
            soloHumanTurnSnapshots.clear()
            latestWebCommentary = null
            localBagTiles = ArrayDeque(decoded.remainingBagTiles)
            currentMatchInitialBag = emptyList()
            highestImportedTurnNumberByMatch[hydratedState.matchId] = maxOf(
                highestImportedTurnNumberByMatch[hydratedState.matchId] ?: 0,
                hydratedState.turnNumber
            )

            turnTransferCoordinator.resolveLocalRemoteSeatIndex(
                state = hydratedState,
                existingBoundSeat = localRemoteSeatByMatchId[hydratedState.matchId],
                localPublicKeyHex = _uiState.value.profile.publicKeyHex,
                matchesLocalPlayerId = ::matchesLocalPlayerId
            )?.let { boundSeat ->
                localRemoteSeatByMatchId[hydratedState.matchId] = boundSeat
            }

            val statusText = when {
                autoImported ->
                    res().getString(R.string.sms_turn_auto_imported_status, hydratedState.activePlayerSeat.displayName)
                targetMode == ConnectionMode.UHF_RADIO ->
                    res().getString(R.string.uhf_turn_received_status, hydratedState.activePlayerSeat.displayName)
                else ->
                    res().getString(R.string.sms_turn_loaded_status, hydratedState.activePlayerSeat.displayName)
            }

            _uiState.value = _uiState.value.copy(
                connectionMode = targetMode,
                activeRuleset = hydratedRuleset,
                lobbySeats = hydratedState.seats,
                activeMatch = applyActiveRackSortIfNeeded(hydratedState),
                draftPlacements = emptyList(),
                draftBlankExchanges = emptyList(),
                livePreview = null,
                selectedCursor = hydratedState.board.startZone.squares().first(),
                pendingBlankCoord = null,
                pendingAmbiguousLoop = null,
                handoffSeatName = null,
                inspectedTile = null,
                aiCommentary = null,
                hintLoading = false,
                activeHint = null,
                coachingLoading = false,
                missedPlayCoaching = null,
                coachingEvaluatedMatchId = null,
                isReplayingSameTiles = false,
                usedHintsInActiveMatch = hydratedState.matchId in _uiState.value.hintedMatchIds,
                statusMessage = statusText
            )
            if (hydratedState.status == MatchStatus.FINISHED) {
                recordRemotelyFinishedMatch(hydratedState, cloudRoomId = null)
            } else {
                persistCurrentMatch(hydratedState)
            }
            bumpWebStateVersion()
        }
        ensureClockTickerRunning()
        return true
    }

    private fun resolveLocalIpv4Address(): String? = turnTransferCoordinator.resolveLocalIpv4Address()

    internal fun postStatus(msg: String) {
        _uiState.value = _uiState.value.copy(statusMessage = msg)
    }

    override fun onCleared() {
        MatchOnScreen.stopTracking(openMatchIds)
        clockTickerJob?.cancel()
        stopObservingFfaOpenRooms()
        detachOnlineFfaListeners()
        ffaGuestTimeoutJob?.cancel()
        if (ffaSameRoomInitialized) ffaSameRoomCoordinator.stopAll()
        stopObservingGrowingHardOpenRooms()
        detachOnlineGrowingHardListeners()
        gbHardGuestTimeoutJob?.cancel()
        if (gbHardSameRoomInitialized) growingHardSameRoomCoordinator.stopAll()
        firebaseCoordinator.prepareForSignOut()
        wasmDownloadJob?.cancel()
        webHostCoordinator.stop()
        synchronized(hostStateLock) {
            webTokenToPlayerId.clear()
        }
        reliableWrapper?.shutdown()
        liveTurnRelayTransport?.shutdown()
        nearbyTransport?.stopAll()
        lanTransport?.stopAll()
        usbDirectTransport?.stop()
        remoteTransport?.closeAll()
    }

    companion object {
        /** How long a fake word stays on the board before the computer challenges it. */
        private const val COMPUTER_CHALLENGE_DELAY_MS = 700L

        /**
         * The lobby's seats for a live match: this phone in its seat and one connected phone in each other.
         * Null unless every other seat is a person on a phone of their own that is connected.
         */
        internal fun seatConnectedPhones(
            seats: List<PlayerSeat>,
            localPeerId: String,
            connected: Map<String, String>
        ): List<PlayerSeat>? {
            val others = seats.filter { it.playerId != localPeerId }
            if (seats.size !in 2..4 || others.size != seats.size - 1 || connected.size != others.size) return null
            if (others.any { it.kind != PlayerKind.HUMAN || it.playerId.startsWith("local-human-") }) return null
            // Someone who already has a seat from the last game keeps it.
            val seated = others.map { it.playerId }.toSet()
            val phones = connected.entries.filter { it.key !in seated }.sortedBy { it.key }.iterator()
            return seats.map { seat ->
                if (seat.playerId == localPeerId) {
                    seat
                } else {
                    val peerId = seat.playerId.takeIf { it in connected } ?: phones.next().key
                    seat.copy(playerId = peerId, displayName = connected.getValue(peerId).ifBlank { seat.displayName })
                }
            }
        }

        fun factory(
            application: Application,
            authenticatedUid: String,
            authenticatedDisplayName: String?,
            authenticatedEmail: String?,
            cloudAccountAvailable: Boolean = true
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return AppViewModel(
                    application = application,
                    authenticatedUid = authenticatedUid,
                    authenticatedDisplayName = authenticatedDisplayName,
                    authenticatedEmail = authenticatedEmail,
                    cloudAccountAvailable = cloudAccountAvailable
                ) as T
            }
        }
    }
}
