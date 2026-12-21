package com.competitivewords.app

import com.competitivewords.app.data.GrowingBoardStorage
import com.competitivewords.app.network.WireCodec
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.lexicon.CompositeLexicon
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
 * PR #3 architecture findings: Chase saves stay out of the folder older app versions read, and
 * Chase lobbies use a representation older peers refuse instead of misreading.
 */
class Pr3ArchitectureFindingsTest {

    private fun startSession(id: String, decayStyle: GrowingBoardEngine.DecayStyle): GrowingBoardEngine.GrowingBoardSession =
        GrowingBoardEngine.startSession(
            sessionId = id,
            mode = GrowingBoardEngine.GrowingBoardMode.SOLO,
            baseRuleset = Ruleset.classic(),
            seats = listOf(PlayerSeat(0, "p1", "Tester", PlayerKind.HUMAN)),
            hardModeDecay = decayStyle != GrowingBoardEngine.DecayStyle.NONE,
            lexicon = CompositeLexicon(emptyList(), splitDigraphs = false),
            rng = Random(7),
            decayStyle = decayStyle
        )

    @Test
    fun chaseSavesLiveOutsideTheFolderOlderVersionsRead() {
        val root = Files.createTempDirectory("cw-gb-chase-isolation").toFile()
        try {
            val storage = GrowingBoardStorage(root)
            val chase = startSession("gb-chase", GrowingBoardEngine.DecayStyle.CHASE)
            val outer = startSession("gb-outer", GrowingBoardEngine.DecayStyle.OUTER_RING)
            assertTrue(storage.saveSession(chase))
            assertTrue(storage.saveSession(outer))

            val legacyDir = File(root, "growing_board_slots")
            val chaseDir = File(root, "growing_board_chase_slots")
            assertFalse(
                "Chase saves must not be written where pre-Chase builds list and resume saves",
                File(legacyDir, "${chase.slotKey}.json").exists()
            )
            assertTrue(File(chaseDir, "${chase.slotKey}.json").exists())
            assertTrue(File(legacyDir, "${outer.slotKey}.json").exists())

            val loaded = storage.loadSession(chase.slotKey)
            assertNotNull(loaded)
            assertEquals(GrowingBoardEngine.DecayStyle.CHASE, loaded!!.effectiveDecayStyle)
            assertEquals(setOf(chase.slotKey, outer.slotKey), storage.listSavedSummaries().map { it.slotKey }.toSet())

            assertTrue(storage.deleteSlot(chase.slotKey))
            assertFalse(File(chaseDir, "${chase.slotKey}.json").exists())
            assertTrue(storage.clearAllSlots())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun chaseSavesFromEarlierBuildsMoveOutOfTheLegacyFolder() {
        val root = Files.createTempDirectory("cw-gb-chase-migration").toFile()
        try {
            val chase = startSession("gb-chase-old", GrowingBoardEngine.DecayStyle.CHASE)
            val legacyDir = File(root, "growing_board_slots").apply { mkdirs() }
            val stray = File(legacyDir, "${chase.slotKey}.json")
            stray.writeText(GrowingBoardStorage.encodeSessionJson(chase).toString())

            val storage = GrowingBoardStorage(root)
            assertFalse(stray.exists())
            assertTrue(File(File(root, "growing_board_chase_slots"), "${chase.slotKey}.json").exists())
            assertEquals("gb-chase-old", storage.loadSession(chase.slotKey)?.sessionId)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun migrationKeepsWhicheverChaseCopyWasSavedLast() {
        val root = Files.createTempDirectory("cw-gb-chase-newest").toFile()
        try {
            val older = startSession("gb-chase-older", GrowingBoardEngine.DecayStyle.CHASE)
            val newer = startSession("gb-chase-newer", GrowingBoardEngine.DecayStyle.CHASE)
            val legacyDir = File(root, "growing_board_slots").apply { mkdirs() }
            val chaseDir = File(root, "growing_board_chase_slots").apply { mkdirs() }

            // A rolled-back build saved to the legacy folder after this build saved to the Chase folder.
            File(chaseDir, "${older.slotKey}.json")
                .writeText(GrowingBoardStorage.encodeSessionJson(older, savedAt = 1_000L).toString())
            File(legacyDir, "${newer.slotKey}.json")
                .writeText(GrowingBoardStorage.encodeSessionJson(newer, savedAt = 2_000L).toString())
            assertEquals("gb-chase-newer", GrowingBoardStorage(root).loadSession(newer.slotKey)?.sessionId)
            assertFalse(File(legacyDir, "${newer.slotKey}.json").exists())

            // And the other way round: the Chase-folder copy is newer, so the stale legacy copy goes.
            File(legacyDir, "${older.slotKey}.json")
                .writeText(GrowingBoardStorage.encodeSessionJson(older, savedAt = 500L).toString())
            val storage = GrowingBoardStorage(root)
            assertEquals("gb-chase-newer", storage.loadSession(newer.slotKey)?.sessionId)
            assertFalse(File(legacyDir, "${older.slotKey}.json").exists())
            assertEquals(1, storage.listSavedSummaries().size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun helloCarriesCapabilitiesAndOlderHellosHaveNone() {
        val hello = PeerMessage.LobbyHello(
            peerId = "peer-a",
            displayName = "Ann",
            lexiconChecksums = emptyMap(),
            gameKind = SameRoomGame.GROWING_HARD,
            capabilities = setOf(SameRoomGame.CAP_CHASE)
        )
        val decoded = WireCodec.decode(WireCodec.encode(hello)) as PeerMessage.LobbyHello
        assertEquals(setOf(SameRoomGame.CAP_CHASE), decoded.capabilities)

        // A hello from a build before Chase has no "caps" field.
        val legacy = JSONObject()
            .put("t", "hello")
            .put("peerId", "peer-b")
            .put("name", "Bo")
            .put("checksums", JSONObject())
            .put("game", SameRoomGame.GROWING_HARD)
        val legacyDecoded = WireCodec.decode(legacy.toString().toByteArray()) as PeerMessage.LobbyHello
        assertTrue(legacyDecoded.capabilities.isEmpty())
    }

    @Test
    fun chaseLobbiesUseTheirOwnGameKindAndKeepTheModeCode() {
        for (code in listOf(2, 3)) {
            val lobby = PeerMessage.FfaLobbySync(
                roomId = "room",
                hostPeerId = "host",
                hostName = "Host",
                growingBoard = true,
                boardSizeOverride = code,
                maxPlayers = 4,
                players = listOf("host" to "Host"),
                started = false,
                gameKind = SameRoomGame.GROWING_HARD_CHASE
            )
            val decoded = WireCodec.decode(WireCodec.encode(lobby)) as PeerMessage.FfaLobbySync
            assertEquals(SameRoomGame.GROWING_HARD_CHASE, decoded.gameKind)
            assertEquals(code, decoded.boardSizeOverride)
        }
        assertTrue(SameRoomGame.isGrowingHard(SameRoomGame.GROWING_HARD))
        assertTrue(SameRoomGame.isGrowingHard(SameRoomGame.GROWING_HARD_CHASE))
        assertFalse(SameRoomGame.isGrowingHard(SameRoomGame.FREE_FOR_ALL))
        // Builds before Chase only accept their own kind, so they leave a Chase lobby.
        assertFalse(SameRoomGame.GROWING_HARD_CHASE == SameRoomGame.GROWING_HARD)
    }
}
