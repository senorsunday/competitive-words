package com.competitivewords.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.firebase.FirestoreErrorHandler
import com.competitivewords.app.firebase.OperationType
import com.competitivewords.app.firebase.QuickReactionId
import com.competitivewords.app.network.NfcJoinManager
import com.competitivewords.app.ui.AdaptiveWidthClass
import com.competitivewords.app.ui.AdaptiveWindowMetrics
import com.competitivewords.app.ui.AppLocalization
import com.competitivewords.app.ui.ConnectionMode
import com.competitivewords.app.ui.CrosswordExportHelper
import com.competitivewords.app.ui.DeviceSaveHelper
import com.competitivewords.app.ui.MessageTurnShareHelper
import com.competitivewords.app.ui.ShareCardRenderer
import com.competitivewords.app.ui.WordSearchExportHelper
import com.competitivewords.app.ui.buildTurnRecapInfo
import com.competitivewords.app.ui.classifyWidth
import com.competitivewords.app.ui.theme.BoardTheme
import com.competitivewords.app.ui.theme.TileTheme
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.ai.RackLeaveEvaluator
import com.competitivewords.core.engine.AchievementCategory
import com.competitivewords.core.engine.AchievementDifficulty
import com.competitivewords.core.engine.AchievementId
import com.competitivewords.core.engine.BadgeTier
import com.competitivewords.core.engine.DailyChallengeGenerator
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.RackSortMode
import com.competitivewords.core.engine.RulesetPresets
import com.competitivewords.core.model.*
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Closes `:app` testing gaps for previously zero-tested modules under Robolectric API 36:
 * - [AppLocalization] language resolution, clock formatting, and exhaustive enum resource mapping
 * - [NfcJoinManager] NDEF intent payload extraction (URI, RTD_TEXT, raw fallback, oversized guard)
 * - [FirestoreErrorHandler] exception unwrapping, permission checks, and cancellation discrimination
 * - [buildTurnRecapInfo] accessibility turn recaps for all 4 action types
 * - [AdaptiveWindowMetrics] & [classifyWidth] foldable/tablet breakpoints
 * - [DeviceSaveHelper] scoped-storage saves & filename sanitization
 * - [ShareCardRenderer], [CrosswordExportHelper], [WordSearchExportHelper] & [MessageTurnShareHelper]
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppCoverageGapsRobolectricTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    // -------------------------------------------------------------------------
    // 1. AppLocalization (resolution, formatting, & exhaustive enum string check)
    // -------------------------------------------------------------------------

    @Test
    fun appLocalization_resolvesLocalesFormatsClockAndMapsAllEnumsAcrossSupportedLanguages() {
        // Explicit override priority & HK/MO Cantonese mapping
        assertEquals("es", AppLocalization.resolveLanguageCode("es-MX", listOf(Locale.US)))
        assertEquals("yue", AppLocalization.resolveLanguageCode("zh-HK", listOf(Locale.US)))
        assertEquals("yue", AppLocalization.resolveLanguageCode("zh_Hant_MO", listOf(Locale.US)))
        assertEquals("zh", AppLocalization.resolveLanguageCode("zh-CN", listOf(Locale.US)))

        // System locale ordered fallback when override is blank or unsupported
        assertEquals(
            "fr",
            AppLocalization.resolveLanguageCode("", listOf(Locale.forLanguageTag("ja-JP"), Locale.CANADA_FRENCH))
        )
        assertEquals(
            "yue",
            AppLocalization.resolveLanguageCode("", listOf(Locale.forLanguageTag("zh-HK")))
        )
        assertEquals(
            "en",
            AppLocalization.resolveLanguageCode("xx", listOf(Locale.forLanguageTag("ja-JP"), Locale.forLanguageTag("ko-KR")))
        )

        // Native names
        for (code in AppLocalization.SUPPORTED_LANGUAGE_CODES) {
            assertTrue(AppLocalization.nativeLanguageName(code).isNotBlank())
        }
        assertEquals("普通话 (拼音)", AppLocalization.nativeLanguageName("zh-pinyin"))
        assertEquals("粵語 (粵拼)", AppLocalization.nativeLanguageName("yue-jyutping"))
        assertEquals("ZZ", AppLocalization.nativeLanguageName("zz"))

        // Clock formatting (positive ceiling to seconds, zero, and negative overtime)
        assertEquals("0:00", AppLocalization.formatClockMillis(0L))
        assertEquals("0:01", AppLocalization.formatClockMillis(1L))
        assertEquals("1:00", AppLocalization.formatClockMillis(60_000L))
        assertEquals("1:01", AppLocalization.formatClockMillis(60_001L))
        assertEquals("-0:01", AppLocalization.formatClockMillis(-1L))
        assertEquals("-2:05", AppLocalization.formatClockMillis(-125_000L))

        // Exhaustive enum resource lookup check across English + sample non-English locales (incl. Cantonese)
        val match = AppTestFixtures.sampleMatchState()
        for (lang in listOf("en", "es", "ru", "zh", "yue")) {
            val res = AppLocalization.localizedResourcesFor(context, lang)
            for (band in AiDifficulty.Band.entries) assertTrue(AppLocalization.aiBandLabel(res, band).isNotBlank())
            for (lvl in listOf(0, 1, 6, 12, 99)) {
                assertTrue(AppLocalization.aiLevelName(res, lvl).isNotBlank())
                assertTrue(AppLocalization.aiLevelLabel(res, lvl).isNotBlank())
                assertTrue(AppLocalization.aiLevelSummary(res, lvl).isNotBlank())
                assertTrue(AppLocalization.computerSeatName(res, lvl).isNotBlank())
            }
            for (style in AiStyle.entries) {
                assertTrue(AppLocalization.aiStyleName(res, style).isNotBlank())
                assertTrue(AppLocalization.aiStyleSummary(res, style).isNotBlank())
            }
            for (kind in BonusLayoutKind.entries) {
                assertTrue(AppLocalization.bonusLayoutKindLabel(res, kind).isNotBlank())
                assertTrue(AppLocalization.bonusLayoutPillLabel(res, kind).isNotBlank())
            }
            for (p in GeometricPattern.entries) assertTrue(AppLocalization.geometricPatternLabel(res, p).isNotBlank())
            for (c in MatchClockMode.entries) assertTrue(AppLocalization.clockModeLabel(res, c).isNotBlank())
            for (m in ConnectionMode.entries) {
                assertTrue(AppLocalization.connectionModeLabel(res, m).isNotBlank())
                assertTrue(AppLocalization.connectionModeDesc(res, m).isNotBlank())
            }
            for (o in ChessOvertimePolicy.entries) assertTrue(AppLocalization.overtimePolicyLabel(res, o).isNotBlank())
            for (cp in ChallengePolicy.entries) assertTrue(AppLocalization.challengePolicyLabel(res, cp).isNotBlank())
            for (code in MatchEngine.InvalidMoveCode.entries) {
                val msg = AppLocalization.invalidMoveMessage(
                    res,
                    MatchEngine.MovePreviewResult.Invalid("fallback", code = code, invalidWords = listOf("ZXQ"))
                )
                assertTrue("InvalidMoveCode $code blank in $lang", msg.isNotBlank())
            }
            for (ec in MatchEndCode.entries) {
                assertTrue(AppLocalization.matchEndReason(res, match.copy(endCode = ec, endReason = "Done")).isNotBlank())
            }
            for (cat in AchievementCategory.entries) assertTrue(AppLocalization.achievementCategoryLabel(res, cat).isNotBlank())
            for (diff in AchievementDifficulty.entries) assertTrue(AppLocalization.achievementDifficultyLabel(res, diff).isNotBlank())
            for (tier in BadgeTier.entries) assertTrue(AppLocalization.badgeTierLabel(res, tier).isNotBlank())
            for (id in AchievementId.entries) {
                assertTrue(AppLocalization.achievementTitle(res, id).isNotBlank())
                assertTrue(AppLocalization.achievementDesc(res, id).isNotBlank())
            }
            for (dt in DailyChallengeGenerator.DailyTheme.entries) assertTrue(AppLocalization.dailyThemeLabel(res, dt).isNotBlank())
            for (bt in BoardTheme.entries) assertTrue(AppLocalization.boardThemeLabel(res, bt).isNotBlank())
            for (tt in TileTheme.entries) assertTrue(AppLocalization.tileThemeLabel(res, tt).isNotBlank())
            for (rs in RackSortMode.entries) assertTrue(AppLocalization.rackSortLabel(res, rs).isNotBlank())
            for (pid in RulesetPresets.PresetId.entries) assertTrue(AppLocalization.presetTitle(res, pid).isNotBlank())
            for (cm in RackLeaveEvaluator.CoachMode.entries) assertTrue(AppLocalization.coachModeLabel(res, cm).isNotBlank())
            for (lr in RackLeaveEvaluator.LeaveReasonCode.entries) {
                assertTrue(AppLocalization.leaveReasonLabel(res, lr, listOf("S", "A", "T")).isNotBlank())
            }
            for (qr in QuickReactionId.entries) assertTrue(AppLocalization.quickReactionLabel(res, qr).isNotBlank())
            assertTrue(AppLocalization.cursorDirectionLabel(res, Axis.HORIZONTAL, 1).isNotBlank())
            assertTrue(AppLocalization.cursorDirectionLabel(res, Axis.HORIZONTAL, -1).isNotBlank())
            assertTrue(AppLocalization.cursorDirectionLabel(res, Axis.VERTICAL, 1).isNotBlank())
            assertTrue(AppLocalization.cursorDirectionLabel(res, Axis.VERTICAL, -1).isNotBlank())
        }
    }

    // -------------------------------------------------------------------------
    // 2. NfcJoinManager (NDEF intent extraction & oversized payload guard)
    // -------------------------------------------------------------------------

    @Test
    fun nfcJoinManager_extractsUriTextRawPayloadsAndSkipsOversizedOrUnrelatedRecords() {
        assertNull(NfcJoinManager.extractPayloadFromIntent(null))
        assertNull(NfcJoinManager.extractPayloadFromIntent(Intent()))

        // 1. URI NDEF record
        val uriPayload = "competitivewords://join?data=CWJ2:TESTINVITE"
        val uriIntent = Intent(NfcAdapter.ACTION_NDEF_DISCOVERED).apply {
            putExtra(
                NfcAdapter.EXTRA_NDEF_MESSAGES,
                arrayOf(NdefMessage(arrayOf(NdefRecord.createUri(uriPayload))))
            )
        }
        assertEquals(uriPayload, NfcJoinManager.extractPayloadFromIntent(uriIntent))

        // 2. Well-known Text NDEF record (RTD_TEXT with language header "en")
        val textMsg = "CWT3:TURN_PAYLOAD_DATA"
        val textIntent = Intent(NfcAdapter.ACTION_NDEF_DISCOVERED).apply {
            putExtra(
                NfcAdapter.EXTRA_NDEF_MESSAGES,
                arrayOf(NdefMessage(arrayOf(NdefRecord.createTextRecord("en", textMsg))))
            )
        }
        assertEquals(textMsg, NfcJoinManager.extractPayloadFromIntent(textIntent))

        // 3. Raw UTF-8 MIME record with recognized Competitive Words token prefix
        val mimeRecord = NdefRecord.createMime(
            "application/octet-stream",
            "CW2:RULESET_PAYLOAD".toByteArray(StandardCharsets.UTF_8)
        )
        val mimeIntent = Intent(NfcAdapter.ACTION_NDEF_DISCOVERED).apply {
            putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, arrayOf(NdefMessage(arrayOf(mimeRecord))))
        }
        assertEquals("CW2:RULESET_PAYLOAD", NfcJoinManager.extractPayloadFromIntent(mimeIntent))

        // 4. Unrelated raw MIME record is ignored (returns null)
        val unrelatedRecord = NdefRecord.createMime(
            "text/plain",
            "hello random tag".toByteArray(StandardCharsets.UTF_8)
        )
        val unrelatedIntent = Intent(NfcAdapter.ACTION_NDEF_DISCOVERED).apply {
            putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, arrayOf(NdefMessage(arrayOf(unrelatedRecord))))
        }
        assertNull(NfcJoinManager.extractPayloadFromIntent(unrelatedIntent))

        // 5. Oversized payload (> MAX_NFC_PAYLOAD_BYTES) is skipped; subsequent valid record still succeeds
        val oversizedBytes = ByteArray(NfcJoinManager.MAX_NFC_PAYLOAD_BYTES + 64) { 'A'.code.toByte() }
        val oversizedRec = NdefRecord.createMime("application/octet-stream", oversizedBytes)
        val validFallbackRec = NdefRecord.createUri("competitivewords://turn?data=CWT3:OK")
        val mixedIntent = Intent(NfcAdapter.ACTION_NDEF_DISCOVERED).apply {
            putExtra(
                NfcAdapter.EXTRA_NDEF_MESSAGES,
                arrayOf(NdefMessage(arrayOf(oversizedRec, validFallbackRec)))
            )
        }
        assertEquals("competitivewords://turn?data=CWT3:OK", NfcJoinManager.extractPayloadFromIntent(mixedIntent))
    }

    // -------------------------------------------------------------------------
    // 3. FirestoreErrorHandler (unwrap, permission check, cancellation check)
    // -------------------------------------------------------------------------

    @Test
    fun firestoreErrorHandler_unwrapsNestedExceptionsAndClassifiesPermissionsAndCancellation() {
        val permErr = FirebaseFirestoreException("denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)
        val unavailErr = FirebaseFirestoreException("offline", FirebaseFirestoreException.Code.UNAVAILABLE)
        val wrappedPerm = RuntimeException("outer", IllegalStateException("mid", permErr))
        val plainErr = IllegalArgumentException("bad input")

        assertSame(permErr, FirestoreErrorHandler.unwrapFirestoreException(wrappedPerm))
        assertNull(FirestoreErrorHandler.unwrapFirestoreException(plainErr))

        assertTrue(FirestoreErrorHandler.isPermissionDenied(permErr))
        assertTrue(FirestoreErrorHandler.isPermissionDenied(wrappedPerm))
        assertFalse(FirestoreErrorHandler.isPermissionDenied(unavailErr))
        assertFalse(FirestoreErrorHandler.isPermissionDenied(plainErr))

        // Cancellation discrimination
        val pureCancel = CancellationException("scope cancelled")
        val wrappedCancel = CancellationException("cancelled by firestore").apply { initCause(permErr) }
        assertTrue(FirestoreErrorHandler.isCoroutineCancellationWithoutFirestoreError(pureCancel))
        assertFalse(FirestoreErrorHandler.isCoroutineCancellationWithoutFirestoreError(wrappedCancel))
        assertFalse(FirestoreErrorHandler.isCoroutineCancellationWithoutFirestoreError(permErr))

        // handleFirestoreError logs without crashing (even with uninitialized Firebase) and rethrows original error
        var caught: Throwable? = null
        try {
            FirestoreErrorHandler.handleFirestoreError(wrappedPerm, OperationType.WRITE, "rooms/r1")
        } catch (t: Throwable) {
            caught = t
        }
        assertSame(wrappedPerm, caught)
    }

    // -------------------------------------------------------------------------
    // 4. TurnClarityAccessibility (buildTurnRecapInfo for all 4 action types)
    // -------------------------------------------------------------------------

    @Test
    fun turnClarityAccessibility_buildsAccurateRecapsForAllTurnActionsAndMissingSeat() {
        val seats = AppTestFixtures.twoHumanSeats("Alice", "Bob")

        val singlePlay = TurnRecord(
            turnNumber = 1,
            seatIndex = 0,
            playerId = "p0",
            action = TurnAction.PlayWords(listOf(TilePlacementInput(Coord(7, 7), 1))),
            formedWords = listOf(FormedWord("AT", Axis.HORIZONTAL, listOf(Coord(6, 7), Coord(7, 7)), score = 4)),
            scoreDelta = 4,
            timestampEpochMs = 1L
        )
        val singleRecap = buildTurnRecapInfo(singlePlay, seats, context.resources)
        assertEquals("Alice played AT", singleRecap.headline)
        assertEquals("+4 pts (1 tile)", singleRecap.detail)
        assertEquals(4, singleRecap.scoreDelta)

        val multiPlay = singlePlay.copy(
            turnNumber = 2,
            seatIndex = 5, // Missing seat falls back to "Player 6"
            action = TurnAction.PlayWords(listOf(TilePlacementInput(Coord(7, 7), 1), TilePlacementInput(Coord(8, 7), 2))),
            formedWords = emptyList(),
            scoreDelta = 12
        )
        val multiRecap = buildTurnRecapInfo(multiPlay, seats, context.resources)
        assertEquals("Player 6", multiRecap.actorName)
        assertEquals("Player 6 played —", multiRecap.headline)
        assertEquals("+12 pts (2 tiles)", multiRecap.detail)

        val swapOne = buildTurnRecapInfo(
            singlePlay.copy(seatIndex = 1, action = TurnAction.TileSwap(listOf(1)), scoreDelta = 0),
            seats,
            context.resources
        )
        assertEquals("Bob swapped 1 tile", swapOne.headline)
        assertEquals("No points scored", swapOne.detail)

        val swapThree = buildTurnRecapInfo(
            singlePlay.copy(seatIndex = 1, action = TurnAction.TileSwap(listOf(1, 2, 3)), scoreDelta = 0),
            seats,
            context.resources
        )
        assertEquals("Bob swapped 3 tiles", swapThree.headline)

        val passRecap = buildTurnRecapInfo(singlePlay.copy(action = TurnAction.Pass, scoreDelta = 0), seats, context.resources)
        assertEquals("Alice passed", passRecap.headline)

        val resignRecap = buildTurnRecapInfo(singlePlay.copy(action = TurnAction.Resign, scoreDelta = 0), seats, context.resources)
        assertEquals("Alice resigned", resignRecap.headline)
        assertEquals("Match ended", resignRecap.detail)
    }

    // -------------------------------------------------------------------------
    // 5. AdaptiveLayout (breakpoint boundaries & metrics)
    // -------------------------------------------------------------------------

    @Test
    fun adaptiveLayout_classifiesWindowWidthBreakpointsAndMetricsAccurately() {
        assertEquals(AdaptiveWidthClass.COMPACT, classifyWidth(360.dp))
        assertEquals(AdaptiveWidthClass.COMPACT, classifyWidth(599.dp))
        assertEquals(AdaptiveWidthClass.MEDIUM, classifyWidth(600.dp))
        assertEquals(AdaptiveWidthClass.MEDIUM, classifyWidth(839.dp))
        assertEquals(AdaptiveWidthClass.EXPANDED, classifyWidth(840.dp))
        assertEquals(AdaptiveWidthClass.EXPANDED, classifyWidth(1280.dp))

        val compact = AdaptiveWindowMetrics(412.dp, 915.dp, AdaptiveWidthClass.COMPACT)
        assertFalse(compact.useTwoPaneLayout)
        assertEquals(16.dp, compact.paneSpacing)
        assertEquals(16.dp, compact.horizontalPadding)

        val medium = AdaptiveWindowMetrics(700.dp, 900.dp, AdaptiveWidthClass.MEDIUM)
        assertTrue(medium.useTwoPaneLayout)
        assertEquals(16.dp, medium.paneSpacing)
        assertEquals(24.dp, medium.horizontalPadding)

        val expanded = AdaptiveWindowMetrics(1024.dp, 768.dp, AdaptiveWidthClass.EXPANDED)
        assertTrue(expanded.useTwoPaneLayout)
        assertEquals(24.dp, expanded.paneSpacing)
        assertEquals(32.dp, expanded.horizontalPadding)
    }

    // -------------------------------------------------------------------------
    // 6. DeviceSaveHelper & Export / Share Bitmap Renderers
    // -------------------------------------------------------------------------

    @Test
    fun deviceSaveHelper_sanitizesFilenamesAndHandlesMissingGifGracefully() {
        // Missing source GIF returns failure cleanly without throwing
        val missingGif = DeviceSaveHelper.saveGifToGallery(
            context,
            File(context.cacheDir, "does_not_exist_${System.nanoTime()}.gif"),
            "../evil/replay.gif"
        )
        assertFalse(missingGif.success)

        // Text document save runs cleanly under Robolectric MediaStore (or gracefully returns SaveResult)
        val htmlSave = DeviceSaveHelper.saveTextDocumentToDownloads(
            context = context,
            content = "<html><body>replay</body></html>",
            rawFileName = "../../my unsafe report!",
            mimeType = "text/html"
        )
        // Robolectric's MediaStore accepts the insert and publish, so a valid save must succeed.
        assertTrue("HTML save must succeed: $htmlSave", htmlSave.success)
        assertFalse("Sanitized path must not contain traversal", htmlSave.locationLabel.contains(".."))
        assertTrue("Fallback extension should be .html", htmlSave.locationLabel.endsWith(".html"))
        assertTrue(htmlSave.locationLabel.startsWith("Downloads/"))

        // PNG bitmap save does not throw
        val tiny = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        try {
            val pngSave = DeviceSaveHelper.savePngToGallery(context, tiny, "  ///  ")
            assertTrue("PNG save must succeed: $pngSave", pngSave.success)
            assertTrue(pngSave.locationLabel.endsWith(".png"))
            assertTrue(pngSave.locationLabel.startsWith("Pictures/"))
        } finally {
            tiny.recycle()
        }
    }

    @Test
    fun visualExporters_renderShareCardCrosswordWordSearchAndMmsBoardBitmapsCleanly() {
        val withBoard = AppTestFixtures.sampleMatchHistoryEntry(matchId = "export-gap-1", withFinalBoard = true)
        val withoutBoard = AppTestFixtures.sampleMatchHistoryEntry(matchId = "export-gap-2", withFinalBoard = false)

        // 1. ShareCardRenderer produces exact 1080x1350 bitmaps with and without board
        val cardWith = ShareCardRenderer.renderMatchHistoryBitmap(
            context,
            withBoard,
            BoardTheme.entries.last(),
            TileTheme.entries.last()
        )
        try {
            assertEquals(1080, cardWith.width)
            assertEquals(1350, cardWith.height)
        } finally {
            cardWith.recycle()
        }
        val cardWithout = ShareCardRenderer.renderMatchHistoryBitmap(context, withoutBoard)
        try {
            assertEquals(1080, cardWithout.width)
            assertEquals(1350, cardWithout.height)
        } finally {
            cardWithout.recycle()
        }

        // 2. CrosswordExportHelper handles null board and renders 1200px PNG sheet (puzzle + answer key)
        assertNull(CrosswordExportHelper.buildPuzzleForEntry(withoutBoard))
        val crossword = CrosswordExportHelper.buildPuzzleForEntry(withBoard)
        assertNotNull(crossword)
        val cwBmp = CrosswordExportHelper.renderCrosswordBitmap(crossword!!, includeAnswerKey = false)
        val cwKeyBmp = CrosswordExportHelper.renderCrosswordBitmap(crossword, includeAnswerKey = true)
        try {
            assertEquals(1200, cwBmp.width)
            assertTrue(cwBmp.height > 400)
            assertEquals(1200, cwKeyBmp.width)
        } finally {
            cwBmp.recycle()
            cwKeyBmp.recycle()
        }

        // 3. WordSearchExportHelper handles null board, seed variation, and renders 1200px PNG sheet
        assertNull(WordSearchExportHelper.buildPuzzleForEntry(withoutBoard))
        val ws0 = WordSearchExportHelper.buildPuzzleForEntry(withBoard, seedOffset = 0L)
        val ws1 = WordSearchExportHelper.buildPuzzleForEntry(withBoard, seedOffset = 1L)
        assertNotNull(ws0)
        assertNotNull(ws1)
        val wsBmp = WordSearchExportHelper.renderPuzzleBitmap(ws0!!, includeAnswerKey = false)
        val wsKeyBmp = WordSearchExportHelper.renderPuzzleBitmap(ws0, includeAnswerKey = true)
        try {
            assertEquals(1200, wsBmp.width)
            assertTrue(wsBmp.height > 400)
            assertEquals(1200, wsKeyBmp.width)
        } finally {
            wsBmp.recycle()
            wsKeyBmp.recycle()
        }

        // 4. MessageTurnShareHelper safely sanitizes matchId and writes board PNG to cacheDir/replays
        val unsafeMatch = AppTestFixtures.sampleMatchState(matchId = "../../evil/match!").copy(turnNumber = 3)
        MessageTurnShareHelper.sendViaMmsRcsWithBoard(context, unsafeMatch, "Your turn!")
        val replaysDir = File(context.cacheDir, "replays")
        val snapshots = replaysDir.listFiles { f ->
            f.name.startsWith("turn_______evil_match__t3_") && f.name.endsWith(".png")
        }.orEmpty()
        assertEquals("Expected one sanitized board snapshot PNG in ${replaysDir.path}", 1, snapshots.size)
        assertTrue(snapshots.single().length() > 0L)
        assertTrue(snapshots.single().canonicalPath.startsWith(replaysDir.canonicalPath))
    }
}
