package com.competitivewords.app

import com.competitivewords.app.data.GrowingBoardStorage
import com.competitivewords.app.data.SecretStorageCipher
import com.competitivewords.app.data.WordDefinitionRepository
import com.competitivewords.app.ui.ReplayGifExporter
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

/**
 * Pure-JVM edge-case tests for `:app` data persistence, secret storage cipher,
 * Wiktionary JSON sanitization, Growing Board multi-slot storage, and GIF export stats.
 */
class AppEdgeCasesTest {

    // -------------------------------------------------------------------------
    // 1. SecretStorageCipher host-JVM round-trip & fail-closed guards
    // -------------------------------------------------------------------------

    @Test
    fun secretStorageCipher_roundTripsPlaintextsAndFailsClosedOnInvalidPayloads() {
        val samples = listOf(
            "",
            "ed25519-private-key-material-0123456789",
            "unicode-secret-日本語-🔑-éàü"
        )
        for (plain in samples) {
            val enc = SecretStorageCipher.encrypt(plain)
            assertTrue("Host JVM fallback must carry jvm1: prefix", enc.startsWith("jvm1:"))
            assertEquals(plain, SecretStorageCipher.decrypt(enc))
        }

        // Fail closed on unprefixed plaintext, ks1: ciphertext on host JVM, bad base64, and blank input
        assertNull(SecretStorageCipher.decrypt("plain-unprefixed-secret"))
        assertNull(SecretStorageCipher.decrypt("ks1:AAAA"))
        assertNull(SecretStorageCipher.decrypt("jvm1:!!!not-valid-base64!!!"))
        assertNull(SecretStorageCipher.decrypt("   "))

        // Keystore deletion on host JVM is a safe no-op
        SecretStorageCipher.deleteKeystoreKey()
    }

    // -------------------------------------------------------------------------
    // 2. WordDefinitionRepository HTML stripping & fallback parsing edge cases
    // -------------------------------------------------------------------------

    @Test
    fun wordDefinitionRepository_stripsHtmlDecodesEntitiesAndFallsBackAcrossLanguages() {
        val htmlPayload = """
            {
              "en": [
                {
                  "partOfSpeech": "   ",
                  "definitions": [
                    { "definition": "<b>   </b>" },
                    { "definition": "<span class='x'>A &amp; B &lt;C&gt; &quot;quoted&quot; it&#39;s&nbsp;&nbsp;clean.</span>" }
                  ]
                }
              ]
            }
        """.trimIndent()

        // Requested 'fr' missing -> falls back to 'en', skips HTML-only entry, defaults blank POS to "term"
        val parsed = WordDefinitionRepository.parseWiktionaryJson(
            word = "quartz",
            wikiLang = "fr",
            jsonBody = htmlPayload,
            sourceUrl = "https://fr.wiktionary.org/wiki/quartz"
        )
        assertNotNull(parsed)
        assertEquals("QUARTZ", parsed!!.word)
        assertEquals("term", parsed.partOfSpeech)
        assertEquals("""A & B <C> "quoted" it's clean.""", parsed.definition)
        assertTrue(parsed.isAdaptedPlainText)
        assertEquals(WordDefinitionRepository.WIKTIONARY_CC_BY_SA_URL, parsed.licenseUrl)

        // Falls back to first arbitrary language key when both wikiLang and "en" are absent
        val otherLangJson = """
            {
              "de": [
                {
                  "partOfSpeech": "Noun",
                  "definitions": [{ "definition": "<i>Ein Wort</i>" }]
                }
              ]
            }
        """.trimIndent()
        val fallback = WordDefinitionRepository.parseWiktionaryJson("wort", "es", otherLangJson, "https://es.wiktionary.org/wiki/wort")
        assertNotNull(fallback)
        assertEquals("Noun", fallback!!.partOfSpeech)
        assertEquals("Ein Wort", fallback.definition)

        // Returns null on empty JSON object or when all definitions are blank/HTML-only
        assertNull(WordDefinitionRepository.parseWiktionaryJson("empty", "en", "{}", "https://en.wiktionary.org/wiki/empty"))
        assertNull(
            WordDefinitionRepository.parseWiktionaryJson(
                "blank",
                "en",
                """{"en":[{"partOfSpeech":"Noun","definitions":[{"definition":"<div>   </div>"}]}]}""",
                "https://en.wiktionary.org/wiki/blank"
            )
        )

        // Offline lookup handles whitespace/casing and missing words cleanly
        assertNull(WordDefinitionRepository.lookupOffline("   "))
        assertNull(WordDefinitionRepository.lookupOffline("ZZZZZZZNOTREAL"))
        val offline = WordDefinitionRepository.lookupOffline("  qi  ")
        assertNotNull(offline)
        assertEquals("QI", offline!!.word)
    }

    // -------------------------------------------------------------------------
    // 3. GrowingBoardStorage multi-slot, traversal, corruption & legacy migration
    // -------------------------------------------------------------------------

    @Test
    fun growingBoardStorage_multiSlotIsolationFinishedAutoDeleteAndTraversalDefense() {
        val tempRoot = Files.createTempDirectory("cw-gb-edge").toFile()
        try {
            val storage = GrowingBoardStorage(tempRoot)
            val seats = listOf(
                PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
                PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
            )
            val soloSession = GrowingBoardEngine.startSession(
                sessionId = "gb-solo-1",
                mode = GrowingBoardEngine.GrowingBoardMode.SOLO,
                baseRuleset = Ruleset.classic(),
                seats = seats.take(1),
                hardModeDecay = false,
                rng = Random(11L)
            )
            val coopHardSession = GrowingBoardEngine.startSession(
                sessionId = "gb-coop-hard-1",
                mode = GrowingBoardEngine.GrowingBoardMode.COOPERATIVE,
                baseRuleset = Ruleset.classic(),
                seats = seats,
                showAllRacks = true,
                hardModeDecay = true,
                rng = Random(22L)
            )

            storage.saveSession(soloSession)
            Thread.sleep(15L) // guarantee strictly increasing savedAt timestamp
            storage.saveSession(coopHardSession)

            val summaries = storage.listSavedSummaries()
            assertEquals(2, summaries.size)
            assertEquals(coopHardSession.slotKey, summaries[0].slotKey)
            assertEquals(soloSession.slotKey, summaries[1].slotKey)

            val loadedCoop = storage.loadSession(coopHardSession.slotKey)
            assertNotNull(loadedCoop)
            assertEquals(coopHardSession.sessionId, loadedCoop!!.sessionId)
            assertTrue(loadedCoop.hardModeDecay)
            assertTrue(loadedCoop.showAllRacks)
            assertEquals(2, loadedCoop.seats.size)

            // Saving a finished session deletes its slot and omits it from summaries
            storage.saveSession(coopHardSession.copy(isFinished = true))
            assertNull(storage.loadSession(coopHardSession.slotKey))
            assertEquals(listOf(soloSession.slotKey), storage.listSavedSummaries().map { it.slotKey })

            // Path traversal & invalid slot keys are strictly rejected without escaping root
            val sentinelOutside = File(tempRoot, "outside.json").apply { writeText("""{"important":true}""") }
            for (badKey in listOf("../outside", "a/b", "", "x".repeat(65), "bad key!")) {
                assertNull("Expected null for invalid slotKey '$badKey'", storage.loadSession(badKey))
                storage.deleteSlot(badKey)
            }
            assertTrue("Path traversal delete must not touch files outside growing_board_slots", sentinelOutside.exists())

            // Corrupt JSON & oversized files are safely ignored
            val slotsDir = File(tempRoot, "growing_board_slots")
            File(slotsDir, "corrupt_slot.json").writeText("{not valid json")
            assertNull(storage.loadSession("corrupt_slot"))
            assertEquals(1, storage.listSavedSummaries().size)

            storage.clearAllSlots()
            assertTrue(storage.listSavedSummaries().isEmpty())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun growingBoardStorage_legacyDecayMigrationInvalidModesAndLangScaleClamp() {
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val base = GrowingBoardEngine.startSession(
            sessionId = "gb-legacy-1",
            mode = GrowingBoardEngine.GrowingBoardMode.COMPETITIVE,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            hardModeDecay = true,
            rng = Random(33L)
        ).copy(
            decaySecondsRemaining = 45,
            decayGraceSecondsRemaining = 12
        )

        // Legacy payload omits seatDecaySec / seatDecayGraceSec and has invalid negative langScale
        val legacyJson = GrowingBoardStorage.encodeSessionJson(base).apply {
            remove("seatDecaySec")
            remove("seatDecayGraceSec")
            put("langScale", -5.0)
        }
        val migrated = GrowingBoardStorage.decodeSessionJson(legacyJson)
        assertNotNull(migrated)
        assertEquals(mapOf(0 to 45, 1 to 45), migrated!!.seatDecaySeconds)
        assertEquals(mapOf(0 to 12, 1 to 12), migrated.seatDecayGraceSeconds)
        assertEquals(1.0, migrated.languageThresholdScale, 0.0001)

        // Unknown mode returns null
        val badMode = GrowingBoardStorage.encodeSessionJson(base).apply { put("mode", "FUTURE_MODE") }
        assertNull(GrowingBoardStorage.decodeSessionJson(badMode))

        // Empty seats returns null
        val emptySeats = GrowingBoardStorage.encodeSessionJson(base).apply { put("seats", JSONArray()) }
        assertNull(GrowingBoardStorage.decodeSessionJson(emptySeats))
    }

    // -------------------------------------------------------------------------
    // 4. ReplayGifExporter.estimateExportStats boundary cases
    // -------------------------------------------------------------------------

    @Test
    fun replayGifExporter_estimateExportStatsClampsRangesFramesAndDelays() {
        // Negative totalMoves -> 1 frame, >= 1 second
        val neg = ReplayGifExporter.estimateExportStats(
            totalMoves = -10,
            options = ReplayGifExporter.GifExportOptions()
        )
        assertEquals(1, neg.first)
        assertTrue(neg.second >= 1)

        // Inverted range (start > end) clamps end to start -> 1 frame
        val inverted = ReplayGifExporter.estimateExportStats(
            totalMoves = 20,
            options = ReplayGifExporter.GifExportOptions(startPlayIndex = 12, endPlayIndex = 4)
        )
        assertEquals(1, inverted.first)

        // Massive move count caps at MAX_FRAMES (72) and clamps delays to [300..5000] / [800..8000]
        val capped = ReplayGifExporter.estimateExportStats(
            totalMoves = 250,
            options = ReplayGifExporter.GifExportOptions(
                startPlayIndex = 0,
                endPlayIndex = 250,
                frameDelayMs = 10,     // clamps to 300ms
                endHoldMs = 99_999     // clamps to 8000ms
            )
        )
        assertEquals(72, capped.first)
        // (71 * 300 + 8000 + 500) / 1000 = (21300 + 8500) / 1000 = 29s
        assertEquals(29, capped.second)
    }
}
