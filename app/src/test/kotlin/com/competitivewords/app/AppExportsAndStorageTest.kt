package com.competitivewords.app

import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.ui.ReplayGifExporter
import com.competitivewords.app.ui.ReplayGifExporter.GifExportOptions
import com.competitivewords.app.ui.ReplayShareHelper
import com.competitivewords.core.engine.ThemeModeEngine
import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.ExecutedBoardShift
import com.competitivewords.core.model.ShiftDirection
import com.competitivewords.core.util.ReplayCodec
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

/**
 * Deep pure-JVM unit tests for `:app` storage and export utilities:
 * - [LocalStorageRepository] custom theme dictionary CRUD, validation, persistence, and backup round-trip
 * - [ReplayGifExporter.estimateExportStats] range clipping, frame cap, and duration clamping
 * - [ReplayShareHelper] portable replay round-trip, blank/shift preservation, and rich text reporting
 */
class AppExportsAndStorageTest {

    private val validThemeWords = listOf(
        "APPLE", "BANANA", "CHERRY", "DATE", "ELDER", "FIG", "GRAPE", "HONEY",
        "KIWI", "LEMON", "MANGO", "NUTMEG", "OLIVE", "PEACH", "QUINOA", "RADISH"
    )

    @Test
    fun customThemeDictionariesCrudValidationPersistenceAndBackupRoundTrip() {
        val dir = Files.createTempDirectory("cw-custom-themes-test").toFile()
        val repo = LocalStorageRepository(dir)
        assertTrue(repo.loadCustomThemeDictionaries().isEmpty())

        // Rejects blank name or under-minimum word count
        val tooFew = ThemeModeEngine.CustomThemeDictionary("bad-1", "Tiny", listOf("CAT", "DOG", "BAT"))
        assertTrue(repo.saveCustomThemeDictionary(tooFew).isEmpty())
        val blankName = ThemeModeEngine.CustomThemeDictionary("bad-2", "   ", validThemeWords)
        assertTrue(repo.saveCustomThemeDictionary(blankName).isEmpty())

        // Saves valid custom theme with sanitized name and deduplicated/sorted words
        val created = ThemeModeEngine.CustomThemeDictionary(
            id = "theme-fruit",
            name = "  Fruit   Basket  ",
            words = validThemeWords.reversed() + listOf("apple", "123", "a"),
            updatedAtEpochMs = 1_700_000_000_000L
        )
        val afterSave = repo.saveCustomThemeDictionary(created)
        assertEquals(1, afterSave.size)
        assertEquals("Fruit Basket", afterSave.first().name)
        assertEquals(validThemeWords.sorted(), afterSave.first().words)

        // Update existing theme by ID replaces cleanly without duplicating
        val updated = created.copy(
            name = "Fruit Basket v2",
            words = validThemeWords + "TOMATO",
            updatedAtEpochMs = 1_700_000_100_000L
        )
        val afterUpdate = repo.saveCustomThemeDictionary(updated)
        assertEquals(1, afterUpdate.size)
        assertEquals("Fruit Basket v2", afterUpdate.first().name)
        assertTrue("TOMATO" in afterUpdate.first().words)

        // Persists across a fresh repository instance on the same directory
        val reloaded = LocalStorageRepository(dir).loadCustomThemeDictionaries()
        assertEquals(1, reloaded.size)
        assertEquals("Fruit Basket v2", reloaded.first().name)

        // Backup export -> import into brand-new directory preserves custom theme dictionaries
        repo.loadOrCreateProfile("ThemeAuthor")
        val backupJson = repo.exportBackupJson()
        val restoredRepo = AppTestFixtures.tempStorageRepo("cw-custom-themes-restore")
        val importRes = restoredRepo.importBackupJson(backupJson)
        assertTrue("Backup import should succeed: ${importRes.exceptionOrNull()}", importRes.isSuccess)
        val restoredThemes = restoredRepo.loadCustomThemeDictionaries()
        assertEquals(1, restoredThemes.size)
        assertEquals("theme-fruit", restoredThemes.first().id)
        assertEquals("Fruit Basket v2", restoredThemes.first().name)
        assertEquals(afterUpdate.first().words, restoredThemes.first().words)

        // Delete removes the custom theme permanently
        val afterDelete = repo.deleteCustomThemeDictionary("theme-fruit")
        assertTrue(afterDelete.isEmpty())
        assertTrue(LocalStorageRepository(dir).loadCustomThemeDictionaries().isEmpty())
    }

    @Test
    fun replayGifExporterEstimatesFramesAndDurationWithClippingAndClamping() {
        // Standard full match: 10 moves -> 11 frames (0..10): 10*1400 + 3200 = 17200ms -> 17s
        val (framesFull, secFull) = ReplayGifExporter.estimateExportStats(10, GifExportOptions())
        assertEquals(11, framesFull)
        assertEquals(17, secFull)

        // Clipped range: plays 2..6 -> 5 frames: 4*1000 + 2000 = 6000ms -> 6s
        val (framesClip, secClip) = ReplayGifExporter.estimateExportStats(
            totalMoves = 20,
            options = GifExportOptions(startPlayIndex = 2, endPlayIndex = 6, frameDelayMs = 1000, endHoldMs = 2000)
        )
        assertEquals(5, framesClip)
        assertEquals(6, secClip)

        // Inverted & out-of-bounds indices clamp cleanly to 1 frame
        val (framesInv, secInv) = ReplayGifExporter.estimateExportStats(
            totalMoves = 5,
            options = GifExportOptions(startPlayIndex = 99, endPlayIndex = 1, endHoldMs = 3000)
        )
        assertEquals(1, framesInv)
        assertEquals(3, secInv)

        // Very long 120-move match caps at MAX_FRAMES = 72
        val (framesCap, _) = ReplayGifExporter.estimateExportStats(120, GifExportOptions())
        assertEquals(72, framesCap)

        // Zero-move match produces 1 frame using clamped hold duration
        val (framesZero, secZero) = ReplayGifExporter.estimateExportStats(
            totalMoves = 0,
            options = GifExportOptions(frameDelayMs = 50, endHoldMs = 100) // hold clamps to 800ms -> 1s
        )
        assertEquals(1, framesZero)
        assertEquals(1, secZero)

        // Extreme delays clamp to [300..5000] step and [800..8000] hold
        val (framesExtreme, secExtreme) = ReplayGifExporter.estimateExportStats(
            totalMoves = 2, // 3 frames
            options = GifExportOptions(frameDelayMs = 99_999, endHoldMs = 99_999) // 2*5000 + 8000 = 18s
        )
        assertEquals(3, framesExtreme)
        assertEquals(18, secExtreme)
    }

    @Test
    fun replayShareHelperRoundTripsPortableReplayWithBlanksShiftsAndRichReport() {
        // Missing finalBoard returns null cleanly
        val noBoard = AppTestFixtures.sampleMatchHistoryEntry(withFinalBoard = false)
        assertNull(ReplayShareHelper.toPortableReplay(noBoard))
        assertNull(ReplayShareHelper.encodeReplayCode(noBoard))

        val shifts = listOf(
            ExecutedBoardShift(
                axis = Axis.HORIZONTAL,
                index = 3,
                direction = ShiftDirection.RIGHT,
                executedAfterTurnNumber = 2,
                movedTileCoords = setOf(Coord(3, 3), Coord(4, 3))
            )
        )
        val entry = AppTestFixtures.sampleMatchHistoryEntry("share-rt-1").copy(shiftHistory = shifts)
        val code = ReplayShareHelper.encodeReplayCode(entry)
        assertNotNull("Expected encoded portable replay code", code)

        val decoded = ReplayCodec.decode(code!!)
        val restored = ReplayShareHelper.fromPortableReplay(decoded, importedId = "imported-1")

        assertEquals("imported-1", restored.matchId)
        assertTrue(restored.isReplay)
        assertEquals(entry.rulesetName, restored.rulesetName)
        assertEquals(entry.finalScores, restored.finalScores)
        assertEquals(entry.highestWord, restored.highestWord)
        assertEquals(entry.playTurnRecords.size, restored.playTurnRecords.size)
        assertEquals(1, restored.shiftHistory.size)
        assertEquals(ShiftDirection.RIGHT, restored.shiftHistory.first().direction)
        assertEquals(2, restored.turnSummaries.size)
        assertTrue(restored.turnSummaries.first().contains("CAT"))

        // Blank tile assignment at (5,3) -> "T" survives full portable round-trip
        val blankTile = restored.finalBoard?.tileAt(Coord(5, 3))?.tile
        assertNotNull(blankTile)
        assertTrue(blankTile!!.isBlank)
        assertEquals("T", blankTile.effectiveSymbol)

        // Rich text report includes winner, scores, best word, board, and play list
        val report = ReplayShareHelper.formatRichTextReport(entry)
        assertTrue(report.contains("Alice"))
        assertTrue(report.contains("Bob"))
        assertTrue(report.contains("Best Word: CAT (+10 pts)"))
        assertTrue(report.contains("Final Board:"))
        assertTrue(report.contains("#2 Bob: ART (+6)"))
    }
}
