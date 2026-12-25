package com.competitivewords.app.ui

import android.content.Context
import android.net.Uri
import com.competitivewords.app.data.LexiconPackRepository
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.core.engine.RackPracticeEngine
import com.competitivewords.core.engine.WordBankEngine
import com.competitivewords.core.engine.WordBankEntry
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.WordOverrideList
import com.competitivewords.core.tiles.LanguageRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Coordinates offline dictionary lookup, Rack/Anagram training challenges, and single-file JSON
 * profile backup export/import via Android Storage Access Framework URIs.
 */
internal class PracticeAndBackupCoordinator(
    private val context: Context,
    private val storage: LocalStorageRepository,
    private val lexiconRepo: LexiconPackRepository
) {
    suspend fun lookupWord(lexiconId: String, rawQuery: String): RackPracticeEngine.LookupResult =
        withContext(Dispatchers.Default) {
            val single = lexiconRepo.loadLexicon(lexiconId)
            val profile = LanguageRegistry.ALL_LANGUAGES[single.ref.languageCode] ?: LanguageRegistry.ENGLISH
            val composite = lexiconRepo.buildCompositeLexicon(listOf(lexiconId), splitDigraphs = true, overrides = WordOverrideList("practice", "Practice"))
            RackPracticeEngine.lookupWord(composite, rawQuery, profile)
        }

    suspend fun generatePracticeChallenge(
        lexiconId: String,
        mode: RackPracticeEngine.PracticeMode = RackPracticeEngine.PracticeMode.STANDARD,
        rackSize: Int = 7,
        includeBlank: Boolean = false
    ): RackPracticeEngine.PracticeChallenge =
        withContext(Dispatchers.Default) {
            val single = lexiconRepo.loadLexicon(lexiconId)
            val profile = LanguageRegistry.ALL_LANGUAGES[single.ref.languageCode] ?: LanguageRegistry.ENGLISH
            val composite = lexiconRepo.buildCompositeLexicon(listOf(lexiconId), splitDigraphs = true, overrides = WordOverrideList("practice", "Practice"))
            RackPracticeEngine.generateChallenge(
                lexicon = composite,
                distribution = profile.distribution,
                rackSize = rackSize,
                mode = mode,
                includeBlank = includeBlank
            )
        }

    suspend fun generateHookDrill(lexiconId: String): RackPracticeEngine.HookDrillChallenge? =
        withContext(Dispatchers.Default) {
            val composite = lexiconRepo.buildCompositeLexicon(listOf(lexiconId), splitDigraphs = true, overrides = WordOverrideList("practice", "Practice"))
            RackPracticeEngine.generateHookDrill(composite)
        }

    suspend fun generateLeaveCoachQuiz(lexiconId: String): RackPracticeEngine.LeaveCoachQuiz? =
        withContext(Dispatchers.Default) {
            val single = lexiconRepo.loadLexicon(lexiconId)
            val profile = LanguageRegistry.ALL_LANGUAGES[single.ref.languageCode] ?: LanguageRegistry.ENGLISH
            val composite = lexiconRepo.buildCompositeLexicon(listOf(lexiconId), splitDigraphs = true, overrides = WordOverrideList("practice", "Practice"))
            RackPracticeEngine.generateLeaveCoachQuiz(
                lexicon = composite,
                distribution = profile.distribution,
                englishValues = single.ref.languageCode.equals("en", ignoreCase = true)
            )
        }

    suspend fun generatePracticeChallengeForWord(
        lexiconId: String,
        entry: WordBankEntry,
        ruleset: Ruleset
    ): RackPracticeEngine.PracticeChallenge =
        withContext(Dispatchers.Default) {
            val composite = lexiconRepo.buildCompositeLexicon(listOf(lexiconId), splitDigraphs = true, overrides = WordOverrideList("practice", "Practice"))
            // Size the rack to hold the whole target word (the practice rack wraps), up to a board width.
            val rackSize = maxOf(7, entry.word.length.coerceAtMost(MAX_STUDY_RACK_SIZE))
            val rack = WordBankEngine.buildStudyRack(entry = entry, ruleset = ruleset, rackSize = rackSize)
            val words = RackPracticeEngine.findAllRackWords(rack, composite)
            RackPracticeEngine.PracticeChallenge(
                tiles = rack,
                validWords = words,
                bestScore = words.firstOrNull()?.score ?: 0,
                hasBingo = words.any { it.isBingo }
            )
        }

    suspend fun evaluatePracticeGuess(
        lexiconId: String,
        challenge: RackPracticeEngine.PracticeChallenge,
        rawGuess: String
    ): RackPracticeEngine.GuessEvaluation = withContext(Dispatchers.Default) {
        val single = lexiconRepo.loadLexicon(lexiconId)
        val profile = LanguageRegistry.ALL_LANGUAGES[single.ref.languageCode] ?: LanguageRegistry.ENGLISH
        val composite = lexiconRepo.buildCompositeLexicon(listOf(lexiconId), splitDigraphs = true, overrides = WordOverrideList("practice", "Practice"))
        RackPracticeEngine.evaluateGuess(challenge, rawGuess, profile, composite)
    }

    suspend fun loadCuratedStudyDeck(
        lexiconId: String,
        kind: RackPracticeEngine.CuratedDeckKind
    ): List<String> = withContext(Dispatchers.Default) {
        val composite = lexiconRepo.buildCompositeLexicon(
            listOf(lexiconId),
            splitDigraphs = true,
            overrides = WordOverrideList("practice", "Practice")
        )
        RackPracticeEngine.buildCuratedDeck(composite, kind)
    }

    /** Returns how many matches were saved without their replay to keep the file small enough to restore. */
    suspend fun exportBackupToUri(uri: Uri, keyPassphrase: CharArray? = null): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val backup = storage.exportBackupWithin(MAX_BACKUP_IMPORT_BYTES, keyPassphrase)
            val bytes = backup.json.toByteArray(Charsets.UTF_8)
            // Check against the same limit Restore enforces, before touching the destination file,
            // so export never produces a backup this app can't read back.
            require(bytes.size <= MAX_BACKUP_IMPORT_BYTES) {
                "Backup is too large to restore (${bytes.size / (1024 * 1024)} MB; limit 10 MB). " +
                    "Clear some match history and try again."
            }
            val out = requireNotNull(context.contentResolver.openOutputStream(uri)) {
                "Unable to open destination file"
            }
            out.use { it.write(bytes) }
            backup.matchesWithoutReplay
        }
    }

    suspend fun importBackupFromUri(uri: Uri, keyPassphrase: CharArray? = null): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val input = requireNotNull(context.contentResolver.openInputStream(uri)) {
                "Unable to open selected backup file"
            }
            val rawBytes = input.use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = stream.read(buf)
                    if (read <= 0) break
                    total += read
                    require(total <= MAX_BACKUP_IMPORT_BYTES) {
                        "Backup file exceeds maximum allowed size (10 MB)"
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
            storage.importBackupJson(rawBytes.toString(Charsets.UTF_8), keyPassphrase).getOrThrow()
        }
    }

    companion object {
        private const val MAX_STUDY_RACK_SIZE = 15
        private const val MAX_BACKUP_IMPORT_BYTES = 10 * 1024 * 1024
    }
}
