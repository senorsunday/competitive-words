package com.competitivewords.app

import com.competitivewords.app.data.GrowingBoardStorage
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.network.WireCodec
import com.competitivewords.app.ui.theme.BoardTheme
import com.competitivewords.app.ui.theme.TileTheme
import com.competitivewords.core.crypto.Ed25519
import com.competitivewords.core.crypto.toHex
import com.competitivewords.core.engine.AchievementId
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.SameRoomGame
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

/**
 * Pure-JVM regression tests for PR #3 batch 2 Android storage and WireCodec fixes.
 */
class Pr3Batch2AndroidFixesTest {

    @Test
    fun growingBoardStorageRoundTripsChaseStartZoneWithExclusionsAndMigratesLegacySnapshot() {
        val root = Files.createTempDirectory("cw-gb-storage-test").toFile()
        val storage = GrowingBoardStorage(root)
        val lex = CompositeLexicon(emptyList(), splitDigraphs = false)
        val initial = GrowingBoardEngine.startSession(
            sessionId = "gb-test-chase",
            mode = GrowingBoardEngine.GrowingBoardMode.SOLO,
            baseRuleset = Ruleset.classic(),
            seats = listOf(PlayerSeat(0, "p1", "Tester", PlayerKind.HUMAN)),
            hardModeDecay = true,
            lexicon = lex,
            rng = Random(42),
            decayStyle = GrowingBoardEngine.DecayStyle.CHASE
        )
        // Trigger one center decay so board.startZone has excluded center coord
        val elapsed = initial.decayGraceSecondsRemaining + initial.decaySecondsRemaining + 1
        val decayed = GrowingBoardEngine.tickDecayTimer(initial, lexicon = lex, elapsedSeconds = elapsed)
        val slot = decayed.sharedSlot()
        val center = Coord(slot.board.width / 2, slot.board.height / 2)
        assertFalse(slot.board.startZone.contains(center))
        assertEquals(8, slot.board.startZone.squares().size)

        val encoded = GrowingBoardStorage.encodeSessionJson(decayed)
        val decoded = GrowingBoardStorage.decodeSessionJson(encoded)
        assertNotNull(decoded)
        val decodedZone = decoded!!.sharedSlot().board.startZone
        assertFalse(decodedZone.contains(center))
        assertEquals(8, decodedZone.squares().size)

        // Legacy snapshot missing "startZone" on a decayed Chase board reconstructs chaseStartZone
        val boardObj = encoded.getJSONObject("slot").getJSONObject("board")
        boardObj.remove("startZone")
        val legacyDecoded = GrowingBoardStorage.decodeSessionJson(encoded)
        assertNotNull(legacyDecoded)
        assertFalse(legacyDecoded!!.sharedSlot().board.startZone.contains(center))
        assertEquals(8, legacyDecoded.sharedSlot().board.startZone.squares().size)
        assertEquals(0, storage.listSavedSummaries().size)
    }

    @Test
    fun localStorageMigratesLegacyProfileKeyTurnCredTileThemeActiveMatchAndDailyStreak7() {
        val root = Files.createTempDirectory("cw-legacy-storage-test").toFile()
        val keyPair = Ed25519.generateKeyPair()
        val privHex = keyPair.privateSeed.toHex()
        val pubHex = keyPair.publicKey.toHex()

        // [21] Legacy player_profile.json with plaintext privateKeyHex
        File(root, "player_profile.json").writeText(
            JSONObject().apply {
                put("displayName", "LegacyUser")
                put("avatarColorHex", 0xFF2E7D32L)
                put("publicKeyHex", pubHex)
                put("privateKeyHex", privHex)
            }.toString()
        )

        // [22] Legacy network_settings.json with plaintext turnCred
        File(root, "network_settings.json").writeText(
            JSONObject().apply {
                put("turnUrl", "turns:turn.example.com:5349")
                put("turnUser", "user1")
                put("turnCred", "legacy-secret-cred")
            }.toString()
        )

        // [23] Legacy accessibility_settings.json specifying boardTheme=MIDNIGHT_OBSIDIAN without tileTheme
        File(root, "accessibility_settings.json").writeText(
            JSONObject().apply {
                put("boardTheme", BoardTheme.MIDNIGHT_OBSIDIAN.name)
            }.toString()
        )

        // [25] Legacy achievements.json with DAILY_STREAK_7
        File(root, "achievements.json").writeText(
            JSONObject().apply {
                put("unlocked", JSONObject().put("DAILY_STREAK_7", 1700000000000L))
            }.toString()
        )

        val repo = LocalStorageRepository(root)

        val profile = repo.loadOrCreateProfile()
        assertEquals(pubHex, profile.publicKeyHex)
        assertEquals(privHex, profile.privateKeyHex)

        val net = repo.loadNetworkSettings()
        assertEquals("legacy-secret-cred", net.turnCredential)

        val acc = repo.loadAccessibilitySettings()
        assertEquals(BoardTheme.MIDNIGHT_OBSIDIAN, acc.boardTheme)
        assertEquals(TileTheme.OCEAN_PORCELAIN, acc.tileTheme)

        val eval = repo.loadAchievements(pubHex)
        assertTrue(eval.updatedUnlockMap.containsKey(AchievementId.DAILY_CHALLENGES_7))

        // [24] Legacy active_match.json cleanup on clearLocalStatsAndHistory
        val legacyActive = File(root, "active_match.json")
        legacyActive.writeText("{}")
        assertTrue(legacyActive.exists())
        repo.clearLocalStatsAndHistory()
        assertFalse(legacyActive.exists())
    }

    @Test
    fun wireCodecPreservesGrowingHardChaseBoardSizeOverrideCodes() {
        for (code in listOf(0, 1, 2, 3)) {
            val lobby = PeerMessage.FfaLobbySync(
                roomId = "room-chase-$code",
                hostPeerId = "host-1",
                hostName = "Host",
                growingBoard = true,
                boardSizeOverride = code,
                maxPlayers = 4,
                players = listOf("host-1" to "Host"),
                started = false,
                gameKind = SameRoomGame.GROWING_HARD
            )
            val decoded = WireCodec.decode(WireCodec.encode(lobby)) as? PeerMessage.FfaLobbySync
            assertNotNull(decoded)
            assertEquals(SameRoomGame.GROWING_HARD, decoded!!.gameKind)
            assertEquals(code, decoded.boardSizeOverride)
        }
    }
}
