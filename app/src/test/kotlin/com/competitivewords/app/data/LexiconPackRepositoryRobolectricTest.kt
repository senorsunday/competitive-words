package com.competitivewords.app.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.core.model.LexiconRef
import com.competitivewords.core.model.WordOverrideList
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
class LexiconPackRepositoryRobolectricTest {

    private lateinit var context: Context
    private lateinit var repo: LexiconPackRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        repo = LexiconPackRepository(context)
    }

    @Test
    fun importLocalWordList_roundTripsChecksumMatchingAndCompositeOverrides() {
        val tempDir = Files.createTempDirectory("cw-lex-import").toFile()
        val wordFile = File(tempDir, "custom_words.txt")
        wordFile.writeText("ZAPPA\nQUORUM\nFIZZLE\nCAT\n")

        val importedRef = repo.importLocalWordList(
            uri = Uri.fromFile(wordFile),
            languageCode = "en",
            displayName = "My Custom Word List"
        )
        assertTrue(importedRef.isUserImported)
        assertEquals("en", importedRef.languageCode)
        assertTrue(LexiconPackRepository.isValidSha256Hex(importedRef.sha256))
        assertTrue(repo.isLexiconAvailable(importedRef.id))
        assertTrue(repo.listInstalledPacks().any { it.id == importedRef.id })

        // Load imported lexicon directly
        val loaded = repo.loadLexicon(importedRef.id)
        assertTrue("ZAPPA" in loaded.words)
        assertTrue("QUORUM" in loaded.words)
        assertFalse("NOTINLIST" in loaded.words)

        // Checksum + language lookup
        assertEquals(importedRef.id, repo.installedIdForChecksum(importedRef.sha256, "en"))
        assertNull(repo.installedIdForChecksum(importedRef.sha256, "es"))
        assertNull(repo.installedIdForChecksum("", "en"))

        assertTrue(repo.installedPackMatches(importedRef.id, importedRef.sha256, "en"))
        assertFalse(repo.installedPackMatches(importedRef.id, importedRef.sha256, "fr"))
        assertFalse(repo.installedPackMatches(importedRef.id, "0".repeat(64), "en"))
        assertTrue(repo.installedPackMatches(LexiconPackRepository.BUNDLED_EN_ID, "anything", "en"))

        // Checksums map includes imported pack and bundled English
        val checksums = repo.installedChecksums()
        assertEquals(importedRef.sha256, checksums[importedRef.id])
        assertTrue(checksums[LexiconPackRepository.BUNDLED_EN_ID].orEmpty().length == 64)

        // Composite lexicon combines imported words + overrides (additions & bans)
        val overrides = WordOverrideList(
            id = "ov-1",
            name = "Custom Overrides",
            addedWords = setOf("XYZZY"),
            bannedWords = setOf("FIZZLE")
        )
        val composite = repo.buildCompositeLexicon(
            lexiconIds = listOf(importedRef.id),
            splitDigraphs = true,
            overrides = overrides
        )
        assertTrue(composite.isValidWord("ZAPPA"))
        assertTrue(composite.isValidWord("XYZZY"))
        assertFalse(composite.isValidWord("FIZZLE"))
    }

    @Test
    fun bundledChecksumsMatchTheLoadedListsAndReplaceOnesSavedByAnOlderVersion() {
        val checksums = repo.installedChecksums()
        for (id in listOf("sv-starter-bundled", "zh-hanzi-starter-bundled", LexiconPackRepository.BUNDLED_EN_ID)) {
            assertEquals("Checksum table for $id", repo.loadLexicon(id).ref.sha256, checksums[id])
        }

        val swedish = repo.loadLexicon("sv-starter-bundled").ref
        val savedBeforeUpdate = swedish.copy(sha256 = "0".repeat(64))
        assertEquals(swedish.sha256, repo.resolveRefWithChecksum(savedBeforeUpdate).sha256)

        val imported = LexiconRef("my-list", "sv", "My list", "1".repeat(64), isUserImported = true)
        assertEquals(imported, repo.resolveRefWithChecksum(imported))
    }

    @Test
    fun remoteCatalogAndDownloadPack_rejectUntrustedUrlsAndInvalidMetadataBeforeNetwork() {
        // Untrusted URLs rejected synchronously
        assertFalse(LexiconPackRepository.isAllowedRemotePackUrl("http://senorsunday.github.io/manifest.json"))
        assertFalse(LexiconPackRepository.isAllowedRemotePackUrl("https://evil.example.com/manifest.json"))
        assertFalse(LexiconPackRepository.isAllowedRemotePackUrl("https://user:pass@github.com/a.lex"))
        assertFalse(LexiconPackRepository.isAllowedRemotePackUrl("https://github.com:8443/a.lex"))
        assertTrue(LexiconPackRepository.isAllowedRemotePackUrl("https://senorsunday.github.io/competitive-words/lexicons/manifest.json"))

        // Invalid pack IDs rejected
        assertFalse(LexiconPackRepository.isValidPackId("../escape"))
        assertFalse(LexiconPackRepository.isValidPackId(""))
        assertFalse(LexiconPackRepository.isValidPackId("bad/slash"))
        assertTrue(LexiconPackRepository.isValidPackId("es-open-v1.0"))

        var catalogThrew = false
        try {
            repo.fetchRemoteCatalog("https://untrusted.example.com/manifest.json")
        } catch (_: IllegalArgumentException) {
            catalogThrew = true
        }
        assertTrue("Untrusted catalog URL must throw IllegalArgumentException", catalogThrew)

        val badShaPack = DownloadablePackDescriptor(
            id = "es-open",
            languageCode = "es",
            displayName = "Spanish",
            downloadUrl = "https://github.com/org/repo/releases/download/v1/es.lex",
            sha256 = "not-a-sha256",
            wordCount = 100
        )
        var badShaThrew = false
        try {
            repo.downloadOpenPack(badShaPack)
        } catch (_: IllegalArgumentException) {
            badShaThrew = true
        }
        assertTrue("Invalid SHA-256 must throw IllegalArgumentException", badShaThrew)

        val badIdPack = badShaPack.copy(id = "../evil", sha256 = "a".repeat(64))
        var badIdThrew = false
        try {
            repo.downloadOpenPack(badIdPack)
        } catch (_: IllegalArgumentException) {
            badIdThrew = true
        }
        assertTrue("Path traversal pack ID must throw IllegalArgumentException", badIdThrew)
    }
}
