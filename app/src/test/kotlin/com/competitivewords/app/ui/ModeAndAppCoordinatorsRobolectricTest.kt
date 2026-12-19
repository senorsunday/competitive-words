package com.competitivewords.app.ui

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.AppTestFixtures
import com.competitivewords.app.data.DailyChallengeProgress
import com.competitivewords.app.data.LexiconPackRepository
import com.competitivewords.app.data.QuickPlaySettings
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.ItemInstance
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.ItemType
import com.competitivewords.core.engine.ItemUnlockProgress
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.RackPracticeEngine
import com.competitivewords.core.engine.WordBankEntry
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import com.competitivewords.core.util.ShareLinkFormat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ModeAndAppCoordinatorsRobolectricTest {

    private lateinit var context: Context
    private lateinit var lexiconRepo: LexiconPackRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        lexiconRepo = LexiconPackRepository(context)
    }

    private fun englishRuleset(width: Int = 9, height: Int = 9): Ruleset {
        val enRef = LexiconRef(
            id = LexiconPackRepository.BUNDLED_EN_ID,
            languageCode = "en",
            displayName = "English",
            sha256 = "",
            isUserImported = false
        )
        return Ruleset.classic().copy(
            id = "test-en-${width}x${height}",
            name = "Test ${width}x${height}",
            boardWidth = width,
            boardHeight = height,
            languageCodes = listOf("en"),
            lexiconRefs = listOf(enRef)
        )
    }

    private fun testProfile(name: String = "Alice"): PlayerProfile = PlayerProfile(
        displayName = name,
        avatarColorHex = 0xFF2E7D32L,
        publicKeyHex = "a".repeat(64),
        privateKeyHex = "b".repeat(64)
    )

    // -------------------------------------------------------------------------
    // 1. SoloModesCoordinator
    // -------------------------------------------------------------------------

    @Test
    fun soloModesCoordinator_resolvesQuickPlayRulesetAndClampsSeats() {
        val coord = SoloModesCoordinator(lexiconRepo)
        val installed = lexiconRepo.listInstalledPacks()
        val active = englishRuleset(15, 15)
        val customSaved = englishRuleset(11, 11).copy(id = "saved-11", name = "Saved 11")

        // Saved ruleset + board size + per-turn clock override
        val resolvedPerTurn = coord.resolveQuickPlayRuleset(
            settings = QuickPlaySettings(
                rulesetId = "saved-11",
                languageCode = "es",
                boardSizeOverride = 13,
                clockModeOverride = MatchClockMode.PER_TURN,
                clockSecondsOverride = 45
            ),
            savedRulesets = listOf(customSaved),
            installedLexicons = installed,
            activeRuleset = active
        )
        assertEquals("saved-11", resolvedPerTurn.id)
        assertEquals(13, resolvedPerTurn.boardWidth)
        assertEquals(13, resolvedPerTurn.boardHeight)
        assertEquals(listOf("es"), resolvedPerTurn.languageCodes)
        assertEquals(MatchClockMode.PER_TURN, resolvedPerTurn.matchClock.mode)
        assertEquals(45, resolvedPerTurn.matchClock.perTurnSeconds)

        // Chess clock default seconds + out-of-range board size ignored + NONE clock mode
        val resolvedChess = coord.resolveQuickPlayRuleset(
            settings = QuickPlaySettings(
                rulesetId = "missing-id",
                boardSizeOverride = 3,
                clockModeOverride = MatchClockMode.CHESS_CLOCK,
                clockSecondsOverride = 0
            ),
            savedRulesets = emptyList(),
            installedLexicons = installed,
            activeRuleset = active.copy(lexiconRefs = emptyList())
        )
        assertEquals(15, resolvedChess.boardWidth)
        assertTrue(resolvedChess.lexiconRefs.isNotEmpty())
        assertEquals(MatchClockMode.CHESS_CLOCK, resolvedChess.matchClock.mode)
        assertEquals(600, resolvedChess.matchClock.chessTotalSeconds)

        val resolvedNone = coord.resolveQuickPlayRuleset(
            settings = QuickPlaySettings(clockModeOverride = MatchClockMode.NONE),
            savedRulesets = emptyList(),
            installedLexicons = installed,
            activeRuleset = active
        )
        assertEquals(MatchClockMode.NONE, resolvedNone.matchClock.mode)

        // Opponent count & AI tier clamping
        val setup = coord.buildCustomizedQuickPlay(
            settings = QuickPlaySettings(aiTier = 999, opponentCount = 10, aiStyle = AiStyle.AGGRESSIVE),
            profile = testProfile(),
            savedRulesets = emptyList(),
            installedLexicons = installed,
            activeRuleset = active,
            res = context.resources
        )
        assertEquals(4, setup.seats.size) // 1 human + 3 bots max
        assertEquals(PlayerKind.HUMAN, setup.seats[0].kind)
        assertTrue(setup.seats.drop(1).all {
            it.kind == PlayerKind.AI && it.aiTier == AiDifficulty.MAX_LEVEL && it.aiStyle == AiStyle.AGGRESSIVE
        })

        val vsOne = coord.buildQuickMatchVsAiSeats(-5, AiStyle.DEFENSIVE, testProfile(), context.resources)
        assertEquals(2, vsOne.size)
        assertEquals(AiDifficulty.MIN_LEVEL, vsOne[1].aiTier)
        assertEquals(AiStyle.DEFENSIVE, vsOne[1].aiStyle)
    }

    @Test
    fun soloModesCoordinator_buildsDailySolitaireAndOrderedBagMatches() {
        val coord = SoloModesCoordinator(lexiconRepo)
        val installed = lexiconRepo.listInstalledPacks()
        val profile = testProfile()
        val ruleset = englishRuleset(15, 15)

        val dailyFresh = coord.buildDailyChallengeMatch(
            isoDate = "2026-12-17",
            profile = profile,
            installedLexicons = installed,
            activeRuleset = ruleset,
            dailyProgress = DailyChallengeProgress(),
            res = context.resources
        )
        assertEquals("2026-12-17", dailyFresh.dailyIsoDate)
        assertFalse(dailyFresh.isReplay)
        assertEquals(2, dailyFresh.state.seats.size)
        assertEquals(ruleset.rackSize, dailyFresh.state.racks[0]?.size)

        val dailyReplay = coord.buildDailyChallengeMatch(
            isoDate = "2026-12-17",
            profile = profile,
            installedLexicons = installed,
            activeRuleset = ruleset,
            dailyProgress = DailyChallengeProgress(completedDates = setOf("2026-12-17")),
            res = context.resources
        )
        assertTrue(dailyReplay.isReplay)

        val solitaire = coord.buildSolitaireMatch(profile, ruleset.copy(lexiconRefs = emptyList()), installed)
        assertEquals(1, solitaire.state.seats.size)
        assertEquals(ruleset.rackSize, solitaire.state.racks[0]?.size)
        assertEquals(solitaire.initialBagTiles.size - ruleset.rackSize, solitaire.remainingBagTiles.size)

        val orderedBag = LanguageRegistry.resolveTileDistribution(ruleset).expandToBagTiles().take(20)
        val seats = AppTestFixtures.twoHumanSeats()
        val ordered = coord.buildOrderedBagMatch(ruleset, seats, orderedBag, isSameTilesReplay = true)
        assertTrue(ordered.isReplay)
        assertEquals(orderedBag.take(7), ordered.state.racks[0])
        assertEquals(orderedBag.drop(7).take(7), ordered.state.racks[1])
        assertEquals(6, ordered.remainingBagTiles.size)
    }

    // -------------------------------------------------------------------------
    // 2. PracticeAndBackupCoordinator
    // -------------------------------------------------------------------------

    @Test
    fun practiceAndBackupCoordinator_practiceToolsAndSafBackupRoundTrip() = runBlocking {
        val storage = AppTestFixtures.tempStorageRepo("cw-practice-backup")
        val coord = PracticeAndBackupCoordinator(context, storage, lexiconRepo)
        val enId = LexiconPackRepository.BUNDLED_EN_ID

        val lookup = coord.lookupWord(enId, "CAT")
        assertTrue(lookup.isExactMatch)

        val challenge = coord.generatePracticeChallenge(enId, RackPracticeEngine.PracticeMode.STANDARD, rackSize = 7)
        assertEquals(7, challenge.tiles.size)
        val eval = coord.evaluatePracticeGuess(enId, challenge, challenge.validWords.firstOrNull()?.word ?: "CAT")
        assertNotNull(eval)

        val hookDrill = coord.generateHookDrill(enId)
        assertNotNull(hookDrill)
        val leaveQuiz = coord.generateLeaveCoachQuiz(enId)
        assertNotNull(leaveQuiz)

        val longEntry = WordBankEntry(word = "COMPETITIVE", bestScore = 30, addedEpochMs = 1L)
        val studyChallenge = coord.generatePracticeChallengeForWord(enId, longEntry, englishRuleset(15, 15))
        assertEquals(11, studyChallenge.tiles.size)

        val deck = coord.loadCuratedStudyDeck(enId, RackPracticeEngine.CuratedDeckKind.TWO_LETTER)
        assertTrue(deck.isNotEmpty())

        // SAF backup export & import (plain + passphrase encrypted + wrong passphrase + oversized)
        storage.saveMatchHistoryEntry(AppTestFixtures.sampleMatchHistoryEntry("bak-m1"))
        val tempDir = Files.createTempDirectory("cw-saf-test").toFile()
        val plainFile = File(tempDir, "backup-plain.json")
        val plainUri = Uri.fromFile(plainFile)

        assertTrue(coord.exportBackupToUri(plainUri).isSuccess)
        assertTrue(plainFile.length() > 0)

        val restoreStorage = AppTestFixtures.tempStorageRepo("cw-practice-restore")
        val restoreCoord = PracticeAndBackupCoordinator(context, restoreStorage, lexiconRepo)
        val plainImport = restoreCoord.importBackupFromUri(plainUri)
        assertTrue("Plain import should succeed: ${plainImport.exceptionOrNull()}", plainImport.isSuccess)
        assertTrue(restoreStorage.loadHistory().any { it.matchId == "bak-m1" })

        val encFile = File(tempDir, "backup-enc.json")
        val encUri = Uri.fromFile(encFile)
        assertTrue(coord.exportBackupToUri(encUri, keyPassphrase = "secret-pass".toCharArray()).isSuccess)

        val wrongPass = restoreCoord.importBackupFromUri(encUri, keyPassphrase = "wrong-pass".toCharArray())
        assertTrue("Wrong passphrase should fail", wrongPass.isFailure)
        val rightPass = restoreCoord.importBackupFromUri(encUri, keyPassphrase = "secret-pass".toCharArray())
        assertTrue("Matching passphrase should succeed: ${rightPass.exceptionOrNull()}", rightPass.isSuccess)

        // Oversized (>10 MB) backup rejected cleanly
        val hugeFile = File(tempDir, "backup-huge.json")
        hugeFile.outputStream().use { out ->
            val chunk = ByteArray(1024 * 1024) { 'A'.code.toByte() }
            repeat(11) { out.write(chunk) }
        }
        val hugeResult = restoreCoord.importBackupFromUri(Uri.fromFile(hugeFile))
        assertTrue("Oversized backup must be rejected", hugeResult.isFailure)
        assertTrue(hugeResult.exceptionOrNull()?.message.orEmpty().contains("10 MB"))
    }

    // -------------------------------------------------------------------------
    // 3. DuplicateModeCoordinator
    // -------------------------------------------------------------------------

    @Test
    fun duplicateModeCoordinator_draftsRoundResolutionAndSandboxBranch() = runBlocking {
        val storage = AppTestFixtures.tempStorageRepo("cw-dup-coord")
        val coord = DuplicateModeCoordinator(storage, lexiconRepo)
        val ruleset = englishRuleset(9, 9)

        val started = coord.startSession(ruleset, aiTier = 3)
        val session = started.session
        val center = Coord(4, 4)
        val tile0 = session.sharedRack.first()

        val placed = coord.placeDraft(session, emptyList(), center, tile0, if (tile0.isBlank) "A" else null)
        assertNotNull(placed)
        assertEquals(1, placed!!.first.size)

        val removed = coord.removeDraftAt(session, placed.first, center)
        assertNotNull(removed)
        assertTrue(removed!!.first.isEmpty())
        assertNull(removed.second)

        val passRound = coord.resolveRound(session, emptyList(), isPass = true)
        assertNotNull(passRound)
        assertEquals(session.roundNumber + 1, passRound!!.nextSession.roundNumber)

        // Sandbox branch from existing board does not overwrite persistent Duplicate stats
        val branched = coord.startSessionFromBoard(
            ruleset = ruleset,
            initialBoard = session.board,
            aiTier = 2,
            startingRoundNumber = 3
        )
        assertNotNull(branched)
        assertTrue(branched!!.session.isSandboxBranch)
        val branchPass = coord.resolveRound(branched.session, emptyList(), isPass = true)
        assertNotNull(branchPass)
        assertNull(branchPass!!.updatedStats)
    }

    // -------------------------------------------------------------------------
    // 4. FreeForAllCoordinator
    // -------------------------------------------------------------------------

    @Test
    fun freeForAllCoordinator_draftsReconciliationTransactionsTicksAndHistory() {
        val storage = AppTestFixtures.tempStorageRepo("cw-ffa-coord")
        val coord = FreeForAllCoordinator(storage, lexiconRepo)
        val ruleset = englishRuleset(7, 7)

        val started = coord.startSession(
            baseRuleset = ruleset,
            humanName = "Alice",
            botCount = 1,
            aiTier = 2,
            growingBoard = true,
            boardSizeOverride = 7
        )
        val session = started.session
        val rack = session.humanRack()
        val c1 = Coord(3, 3)
        val c2 = Coord(4, 3)

        val (d1, _) = coord.placeDraft(session, emptyList(), emptyList(), c1, rack[0], if (rack[0].isBlank) "A" else null)
        val (d2, _) = coord.placeDraft(session, d1, emptyList(), c2, rack[1], if (rack[1].isBlank) "T" else null)
        assertEquals(2, d2.size)

        val (afterRemove, _) = coord.removeDraftAt(session, d2, emptyList(), c2)
        assertEquals(1, afterRemove.size)

        val (afterUndo, _, undoneCoord) = coord.undoLastDraft(session, d2, emptyList())
        assertEquals(1, afterUndo.size)
        assertEquals(c2, undoneCoord)

        // Transaction swap & play null checks
        assertNull(coord.applySwapForTransaction(session, session.humanSeatIndex(), emptyList()))
        assertNull(coord.applyPlayForTransaction(session, session.humanSeatIndex(), emptyList(), emptyList()))
        val swapped = coord.applySwapForTransaction(session, session.humanSeatIndex(), listOf(rack.first().id))
        assertNotNull(swapped)

        // Remote reconciliation: simulate ring expansion (+1 ring => +2 width) and an opponent occupying (4,4)
        val expandedBoard = Board(
            width = session.board.width + 2,
            height = session.board.height + 2,
            topology = session.board.topology,
            bonusSquares = emptyMap(),
            startZone = StartZone(4..4, 4..4),
            placedTiles = mapOf(
                Coord(4, 4) to PlacedTile(Coord(4, 4), Tile(999, "Z", 10), placedOnTurn = 1)
            )
        )
        val remoteNext = session.copy(board = expandedBoard)
        val reconciled = coord.reconcileDraftsAfterRemoteUpdate(
            prevSession = session,
            nextSession = remoteNext,
            seatIndex = session.humanSeatIndex(),
            currentDrafts = d2,
            currentBlankExchanges = emptyList()
        )
        assertTrue(reconciled.boardExpandedByOneRing)
        // c1=(3,3) shifted to (4,4) collides with remote tile; c2=(4,3) shifted to (5,4) survives
        assertEquals(1, reconciled.collidedDraftCount)
        assertEquals(listOf(Coord(5, 4)), reconciled.drafts.map { it.coord })

        // Finished remote session clears all drafts
        val finishedRemote = coord.reconcileDraftsAfterRemoteUpdate(
            prevSession = session,
            nextSession = session.copy(isFinished = true),
            seatIndex = session.humanSeatIndex(),
            currentDrafts = d2,
            currentBlankExchanges = emptyList()
        )
        assertTrue(finishedRemote.drafts.isEmpty())

        // Tick & finish + history variant tags
        val (tickOut, _) = coord.tickRealTime(session, deltaMs = 500L, currentDrafts = emptyList(), currentBlankExchanges = emptyList())
        assertFalse(tickOut.session.isFinished)

        val finished = coord.finishSession(session)
        assertTrue(finished.session.isFinished)
        assertNotNull(finished.finishedEntry)
        assertEquals("Free-for-All · Growing", finished.finishedEntry!!.rulesetName)
        assertTrue(finished.savedHistory.orEmpty().any { it.matchId == session.sessionId })

        val mpSession = coord.startMultiplayerSession(
            baseRuleset = ruleset,
            humanPlayers = listOf("p1" to "Alice", "p2" to "Bob"),
            growingBoard = false,
            boardSizeOverride = 9
        )
        assertEquals("Free-for-All Online", coord.buildHistoryEntry(mpSession).rulesetName)
    }

    // -------------------------------------------------------------------------
    // 5. GrowingBoardCoordinator
    // -------------------------------------------------------------------------

    @Test
    fun growingBoardCoordinator_slotsLexiconsDraftsDecayAiAndFinish() {
        val storage = AppTestFixtures.tempStorageRepo("cw-gb-coord")
        val coord = GrowingBoardCoordinator(storage, lexiconRepo)
        val ruleset = englishRuleset(7, 7)

        // Missing lexicon check
        assertTrue(coord.missingLexiconPacks(ruleset).isEmpty())
        val bogusRef = LexiconRef("nonexistent-pack", "xx", "Missing", "0".repeat(64), isUserImported = true)
        assertEquals(1, coord.missingLexiconPacks(ruleset.copy(lexiconRefs = listOf(bogusRef))).size)

        // Start Competitive Hard Decay session (1 human + 1 AI)
        val started = coord.startSession(
            mode = GrowingBoardEngine.GrowingBoardMode.COMPETITIVE,
            baseRuleset = ruleset,
            localPlayerName = "Alice",
            playerCount = 2,
            humanCount = 1,
            aiTier = 2,
            showAllRacks = false,
            hardModeDecay = true
        )
        assertFalse(started.saveFailed)
        assertTrue(started.savedSlots.any { it.slotKey == started.session.slotKey })
        assertNotNull(coord.resumeSavedSlot(started.session.slotKey))

        val session = started.session
        val rack = session.activeRack()
        val c1 = Coord(0, 0)
        val (d1, _) = coord.placeDraft(session, emptyList(), emptyList(), c1, rack[0], if (rack[0].isBlank) "A" else null)
        assertEquals(1, d1.size)
        val (dRemoved, _) = coord.removeDraftAt(session, d1, emptyList(), c1)
        assertTrue(dRemoved.isEmpty())
        val (dUndone, _, undoneCoord) = coord.undoLastDraft(session, d1, emptyList())
        assertTrue(dUndone.isEmpty())
        assertEquals(c1, undoneCoord)

        // Hard mode decay tick
        val decayTick = coord.tickDecaySecond(session, d1, emptyList(), elapsedSeconds = 1)
        assertNotNull(decayTick)
        assertTrue(decayTick!!.session.decaySecondsForSeat(0) < session.decaySecondsForSeat(0))

        // Non-hard-mode returns null for decay tick
        val normalSolo = coord.startSession(
            mode = GrowingBoardEngine.GrowingBoardMode.SOLO,
            baseRuleset = ruleset,
            localPlayerName = "Solo",
            playerCount = 1,
            humanCount = 1,
            aiTier = 1,
            showAllRacks = false,
            hardModeDecay = false
        ).session
        assertNull(coord.tickDecaySecond(normalSolo, emptyList()))

        // Multiplayer promotion: SOLO with 2 seats becomes COMPETITIVE
        val mpOutcome = coord.startMultiplayerSession(
            mode = GrowingBoardEngine.GrowingBoardMode.SOLO,
            baseRuleset = ruleset,
            seats = AppTestFixtures.twoHumanSeats(),
            showAllRacks = true
        )
        assertEquals(GrowingBoardEngine.GrowingBoardMode.COMPETITIVE, mpOutcome.session.mode)

        // Swap on human turn advances to AI seat, then stepAiTurn resolves AI turn
        val afterSwap = coord.submitHumanSwap(session, listOf(rack.first().id))
        assertNotNull(afterSwap)
        assertEquals(PlayerKind.AI, afterSwap!!.session.activeSeat().kind)
        val afterAi = coord.stepAiTurn(afterSwap.session)
        assertTrue(
            "Expected AI turn to advance turnNumber or finish session",
            afterAi.session.turnNumber > afterSwap.session.turnNumber || afterAi.session.isFinished
        )

        // Finish session with resignation records history, stats, and deletes resume slot
        val finished = coord.finishSession(afterAi.session, resigningSeatIndex = 0)
        assertTrue(finished.session.isFinished)
        assertNotNull(finished.finishedEntry)
        assertTrue(finished.finishedEntry!!.endReason.contains("resigned"))
        assertNotNull(finished.stats)
        assertNull(coord.resumeSavedSlot(afterAi.session.slotKey))

        // Slot deletion & clearAllSavedSlots
        val persisted = coord.persistSession(normalSolo)
        assertTrue(persisted.saved)
        val afterDelete = coord.deleteSavedSlot(normalSolo.slotKey)
        assertTrue(afterDelete.none { it.slotKey == normalSolo.slotKey })
        coord.persistSession(normalSolo)
        assertTrue(coord.clearAllSavedSlots().isEmpty())
    }

    // -------------------------------------------------------------------------
    // 6. ItemModeCoordinator
    // -------------------------------------------------------------------------

    @Test
    fun itemModeCoordinator_draftsPassItemsFrenzyAiAndEarlyQuitCredit() {
        val storage = AppTestFixtures.tempStorageRepo("cw-item-coord")
        val coord = ItemModeCoordinator(storage, lexiconRepo)
        val ruleset = englishRuleset(9, 9)
        val progress = ItemUnlockProgress()

        val started = coord.startSession(
            baseRuleset = ruleset,
            humanName = "Alice",
            botCount = 1,
            aiTier = 2,
            boardSize = 9,
            progress = progress
        )
        val session = started.session
        val rack = session.racks[0].orEmpty()
        assertTrue(rack.isNotEmpty())

        val (d1, _) = coord.placeDraft(session, emptyList(), emptyList(), Coord(4, 4), rack[0], if (rack[0].isBlank) "A" else null)
        assertEquals(1, d1.size)
        val (dRemoved, _) = coord.removeDraftAt(session, d1, emptyList(), Coord(4, 4))
        assertTrue(dRemoved.isEmpty())

        // Non-frenzy tickFrenzy is a safe no-op
        val (noFrenzyOut, noFrenzyUpdate) = coord.tickFrenzy(session, 500L, d1, emptyList(), progress)
        assertEquals(session, noFrenzyOut.session)
        assertFalse(noFrenzyUpdate.frenzyJustEnded)

        // Use an item (give seat 0 a FREE_MULLIGAN item)
        val heldItem = ItemInstance(instanceId = 777, type = ItemType.FREE_MULLIGAN)
        val withItem = session.copy(inventories = session.inventories + (0 to listOf(heldItem)))
        val used = coord.useItem(
            session = withItem,
            instanceId = 777,
            target = ItemModeEngine.ItemTarget.None,
            currentProgress = progress,
            localPlayerId = "local-player-1"
        )
        assertNotNull(used)
        assertEquals(1, used!!.updatedProgress?.totalItemsUsed)

        // Pass advances to AI seat, then runAiTurn executes bot move
        val afterPass = coord.applyPass(used.session, used.updatedProgress ?: progress, localPlayerId = "local-player-1")
        assertNotNull(afterPass)
        assertEquals(PlayerKind.AI, afterPass!!.session.activeSeat().kind)
        val afterAi = coord.runAiTurn(afterPass.session, used.updatedProgress ?: progress, localPlayerId = "local-player-1")
        assertTrue(
            "Expected Item Mode AI turn to advance turnNumber or finish session",
            afterAi.session.turnNumber > afterPass.session.turnNumber || afterAi.session.isFinished
        )

        // Early finish below threshold does NOT credit matchesPlayedDelta
        val finishedEarly = coord.finishSession(afterAi.session, used.updatedProgress ?: progress, localPlayerId = "local-player-1")
        assertTrue(finishedEarly.session.isFinished)
        val finishedEntry = requireNotNull(finishedEarly.finishedEntry)
        assertEquals("Item Mode", finishedEntry.rulesetName)
        assertNull(finishedEarly.unsavedHistoryEntry)
        assertEquals(0, (finishedEarly.updatedProgress ?: used.updatedProgress ?: progress).matchesPlayed)

        // retryHistorySave & clearingPendingAchievementUpdates work cleanly
        assertNotNull(coord.retryHistorySave(finishedEntry))
        val clearedVal = coord.clearingPendingAchievementUpdates { "ok" }
        assertEquals("ok", clearedVal)

        // Multiplayer session start
        val mp = coord.startMultiplayerSession(ruleset, AppTestFixtures.twoHumanSeats(), progress, sessionId = "item-mp-1")
        assertEquals("item-mp-1", mp.session.sessionId)
        assertEquals(2, mp.session.seats.size)
    }

    // -------------------------------------------------------------------------
    // 7. TurnTransferCoordinator
    // -------------------------------------------------------------------------

    @Test
    fun turnTransferCoordinator_encodesAndDecodesMessageAndUhfTurns() {
        val coord = TurnTransferCoordinator()
        val match = AppTestFixtures.sampleMatchState("turn-xfer-1")
        val remainingBag = LanguageRegistry.resolveTileDistribution(match.ruleset).expandToBagTiles().drop(14)

        val encodedMsg = coord.encodeMessageTurn(match, remainingBag, ShareLinkFormat.DIRECT_URI)
        assertNotNull(encodedMsg)
        assertTrue(encodedMsg!!.code.startsWith("CWT"))
        assertTrue(encodedMsg.shareBody.contains(encodedMsg.code))

        val decodedMsg = coord.decodeMessageTurn(encodedMsg.shareBody)
        assertNotNull(decodedMsg)
        assertEquals(match.matchId, decodedMsg!!.second.state.matchId)
        assertEquals(remainingBag.size, decodedMsg.second.remainingBagTiles.size)
        assertNull(coord.decodeMessageTurn("not a valid turn code at all"))

        val uhfBytes = coord.encodeUhfTurnBytes(match, remainingBag)
        assertNotNull(uhfBytes)
        val decodedUhf = coord.decodeUhfTurnBytes(uhfBytes!!)
        assertNotNull(decodedUhf)
        assertEquals(match.matchId, decodedUhf!!.state.matchId)
        assertNull(coord.decodeUhfTurnBytes(byteArrayOf(0x00, 0x01, 0x02, 0x7F)))
    }
}
