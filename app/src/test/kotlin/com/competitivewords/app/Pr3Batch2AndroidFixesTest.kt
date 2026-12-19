package com.competitivewords.app

import com.competitivewords.app.data.GrowingBoardStorage
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.network.WireCodec
import com.competitivewords.app.ui.theme.BoardTheme
import com.competitivewords.app.ui.theme.TileTheme
import com.competitivewords.core.engine.AchievementId
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.TileDistribution
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.SameRoomGame
import com.competitivewords.core.security.CryptoIdentity
import org.json.JSONArray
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
        val initial = GrowingBoardEngine.createSession(
            mode = GrowingBoardEngine.GrowingBoardMode.SOLO,
            seats = listOf(PlayerSeat(0, "p1", "Tester", PlayerKind.HUMAN)),
            tileDistribution = TileDistribution.englishStandard(),
            hardModeDecay = true,
            decayStyle = GrowingBoardEngine.DecayStyle.CHASE,
            random = Random(42)
        )
        // Trigger one center decay so board.startZone has excluded center coord
        val decayed = GrowingBoardEngine.tickDecay(initial, elapsedSeconds = initial.decaySecondsRemaining + 1)
        val slot = decayed.slots.first()
        assertFalse(slot.board.startZone.contains(Coord(2, 2)))
        assertEquals(8, slot.board.startZone.squares().size)

        val encoded = GrowingBoardStorage.encodeSessionJson(decayed)
        val decoded = GrowingBoardStorage.decodeSessionJson(encoded)
        assertNotNull(decoded)
        val decodedZone = decoded!!.slots.first().board.startZone
        assertFalse(decodedZone.contains(Coord(2, 2)))
        assertEquals(8, decodedZone.squares().size)

        // Legacy snapshot missing "startZone" on a decayed Chase board reconstructs chaseStartZone
        val slotsArr = encoded.getJSONArray("slots")
        val boardObj = slotsArr.getJSONObject(0).getJSONObject("board")
        boardObj.remove("startZone")
        val legacyDecoded = GrowingBoardStorage.decodeSessionJson(encoded)
        assertNotNull(legacyDecoded)
        assertFalse(legacyDecoded!!.slots.first().board.startZone.contains(Coord(2, 2)))
        assertEquals(8, legacyDecoded.slots.first().board.startZone.squares().size)
        assertEquals(0, storage.listSavedSlots().size)
    }

    @Test
    fun localStorageMigratesLegacyProfileKeyTurnCredTileThemeActiveMatchAndDailyStreak7() {
        val root = Files.createTempDirectory("cw-legacy-storage-test").toFile()
        val generated = CryptoIdentity.generate("LegacyUser")

        // [21] Legacy profile.json with plaintext privateKeyHex
        File(root, "profile.json").writeText(
            JSONObject().apply {
                put("playerId", generated.playerId)
                put("displayName", "LegacyUser")
                put("publicKeyHex", generated.publicKeyHex)
                put("privateKeyHex", generated.privateKeyHex)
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

        // [23] Legacy accessibility.json specifying boardTheme=MIDNIGHT_OBSIDIAN without tileTheme
        File(root, "accessibility.json").writeText(
            JSONObject().apply {
                put("boardTheme", BoardTheme.MIDNIGHT_OBSIDIAN.name)
            }.toString()
        )

        // [25] Legacy achievements.json with DAILY_STREAK_7
        File(root, "achievements.json").writeText(
            JSONObject().apply {
                put("unlocked", JSONArray().put("DAILY_STREAK_7"))
            }.toString()
        )

        val repo = LocalStorageRepository(root)

        val profile = repo.loadOrCreateProfile()
        assertEquals(generated.playerId, profile.playerId)
        assertEquals(generated.privateKeyHex, profile.privateKeyHex)

        val net = repo.loadNetworkSettings()
        assertEquals("legacy-secret-cred", net.turnCredential)

        val acc = repo.loadAccessibilitySettings()
        assertEquals(BoardTheme.MIDNIGHT_OBSIDIAN, acc.boardTheme)
        assertEquals(TileTheme.OBSIDIAN_GOLD, acc.tileTheme)

        val unlocked = repo.loadUnlockedAchievements()
        assertTrue(unlocked.contains(AchievementId.DAILY_CHALLENGES_7))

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
            val offer = PeerMessage.SameRoomOffer(
                roomId = "room-chase-$code",
                hostName = "Host",
                game = SameRoomGame.GROWING_HARD,
                languageCode = "en",
                maxPlayers = 4,
                boardSizeOverride = code
            )
            val decoded = WireCodec.decode(WireCodec.encode(offer)) as? PeerMessage.SameRoomOffer
            assertNotNull(decoded)
            assertEquals(SameRoomGame.GROWING_HARD, decoded!!.game)
            assertEquals(code, decoded.boardSizeOverride)
        }
    }
}
