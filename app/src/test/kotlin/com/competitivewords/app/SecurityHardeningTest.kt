package com.competitivewords.app

import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.data.SecretStorageCipher
import com.competitivewords.app.network.DirectPeerLink
import com.competitivewords.app.network.LanSocketTransport
import com.competitivewords.app.network.LocalWebHostServer
import com.competitivewords.app.network.NearbyConnectionsTransport
import com.competitivewords.app.network.NetworkSettings
import com.competitivewords.app.network.NfcHcePayloadStore
import com.competitivewords.app.network.PeerChannelCrypto
import com.competitivewords.app.network.RemoteRelayTransport
import com.competitivewords.app.network.WebActionResult
import com.competitivewords.app.network.WebHostBridge
import com.competitivewords.app.network.WebJoinResult
import com.competitivewords.app.network.WebLobbySnapshot
import com.competitivewords.app.ui.TurnTransferCoordinator
import com.competitivewords.core.ai.AiCommentaryMessage
import com.competitivewords.core.crypto.Ed25519
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.PlayedTileInspection
import com.competitivewords.core.model.Board
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.StartZone
import com.competitivewords.core.model.TilePlacementInput
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class SecurityHardeningTest {

    @Test
    fun secretStorageCipherRoundTripsAndRejectsTampering() {
        val secret = "super-secret-ed25519-key-material"
        val enc = SecretStorageCipher.encrypt(secret)
        assertFalse("Encrypted output must not contain plaintext secret", enc.contains(secret))
        assertEquals(secret, SecretStorageCipher.decrypt(enc))

        assertNull("Unknown format prefix must be rejected", SecretStorageCipher.decrypt("unknown:abc123"))
        assertNull("Corrupted payload must be rejected", SecretStorageCipher.decrypt("jvm1:!!!not-base64!!!"))
    }

    @Test
    fun localStorageRepositoryEncryptsSecretsAndMigratesLegacyPlaintext() {
        val tempRoot = Files.createTempDirectory("cw-sec-repo").toFile()
        val secretsDir = File(tempRoot, "cw_secrets")
        val dataDir = File(tempRoot, "competitive_words")
        try {
            // Seed legacy plaintext player_profile.json and network_settings.json
            dataDir.mkdirs()
            val legacyProfile = Ed25519.createProfile("LegacyPlayer")
            File(dataDir, "player_profile.json").writeText(
                JSONObject().apply {
                    put("displayName", legacyProfile.displayName)
                    put("avatarColorHex", legacyProfile.avatarColorHex)
                    put("publicKeyHex", legacyProfile.publicKeyHex)
                    put("privateKeyHex", legacyProfile.privateKeyHex)
                }.toString(2)
            )
            File(dataDir, "network_settings.json").writeText(
                JSONObject().apply {
                    put("signalingUrl", "wss://competitive-words-signaling.fly.dev/ws")
                    put("turnUrl", "turns:turn.example.com:5349")
                    put("turnUser", "alice")
                    put("turnCred", "my-turn-password-123")
                }.toString(2)
            )

            val repo = LocalStorageRepository(dataDir, secretsDir)
            val loadedProfile = repo.loadOrCreateProfile()
            val loadedNet = repo.loadNetworkSettings()

            assertEquals(legacyProfile.privateKeyHex, loadedProfile.privateKeyHex)
            assertEquals("my-turn-password-123", loadedNet.turnCredential)

            // Plaintext secrets must have been scrubbed from standard JSON files
            val profileDisk = File(dataDir, "player_profile.json").readText()
            val netDisk = File(dataDir, "network_settings.json").readText()
            assertFalse("player_profile.json must not contain privateKeyHex", profileDisk.contains("privateKeyHex"))
            assertFalse("player_profile.json must not leak raw private key", profileDisk.contains(legacyProfile.privateKeyHex))
            assertFalse("network_settings.json must not contain turnCred", netDisk.contains("turnCred"))
            assertFalse("network_settings.json must not leak TURN password", netDisk.contains("my-turn-password-123"))

            // Encrypted secrets file must exist in separate secretsDir without plaintext
            val secretsFile = File(secretsDir, "device_secrets.enc")
            assertTrue(secretsFile.exists())
            val secretsDisk = secretsFile.readText()
            assertFalse(secretsDisk.contains(legacyProfile.privateKeyHex))
            assertFalse(secretsDisk.contains("my-turn-password-123"))

            // Manual backup export & import must still round-trip cleanly into encrypted storage
            val backupJson = repo.exportBackupJson()
            val restoreDir = Files.createTempDirectory("cw-sec-restore").toFile()
            try {
                val restoredRepo = LocalStorageRepository(File(restoreDir, "competitive_words"), File(restoreDir, "cw_secrets"))
                val res = restoredRepo.importBackupJson(backupJson)
                assertTrue(res.isSuccess)
                assertEquals(legacyProfile.privateKeyHex, restoredRepo.loadOrCreateProfile().privateKeyHex)
                assertEquals("my-turn-password-123", restoredRepo.loadNetworkSettings().turnCredential)
                assertFalse(File(restoreDir, "competitive_words/player_profile.json").readText().contains(legacyProfile.privateKeyHex))
            } finally {
                restoreDir.deleteRecursively()
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun peerChannelCryptoAuthenticatesKeyExchangeAndMatchesSafetyCodes() {
        val aliceProfile = Ed25519.createProfile("Alice")
        val bobProfile = Ed25519.createProfile("Bob")
        val aliceKp = PeerChannelCrypto.generateEphemeralKeyPair()
        val bobKp = PeerChannelCrypto.generateEphemeralKeyPair()
        val alicePub = PeerChannelCrypto.encodePublicKey(aliceKp)
        val bobPub = PeerChannelCrypto.encodePublicKey(bobKp)

        val sigFromAlice = PeerChannelCrypto.signKeyExchange(
            aliceProfile.privateKeyHex,
            aliceProfile.publicKeyHex,
            bobProfile.publicKeyHex,
            alicePub
        )
        assertTrue(
            PeerChannelCrypto.verifyKeyExchange(
                remotePeerIdPublicKeyHex = aliceProfile.publicKeyHex,
                remotePeerId = aliceProfile.publicKeyHex,
                localPeerId = bobProfile.publicKeyHex,
                remoteEphemeralPubKeyEncoded = alicePub,
                signatureHex = sigFromAlice
            )
        )
        // MitM substituting Bob's pubkey under Alice's signature must fail
        assertFalse(
            PeerChannelCrypto.verifyKeyExchange(
                remotePeerIdPublicKeyHex = aliceProfile.publicKeyHex,
                remotePeerId = aliceProfile.publicKeyHex,
                localPeerId = bobProfile.publicKeyHex,
                remoteEphemeralPubKeyEncoded = bobPub,
                signatureHex = sigFromAlice
            )
        )

        val sasA = PeerChannelCrypto.computeSafetyCode(alicePub, bobPub, aliceProfile.publicKeyHex, bobProfile.publicKeyHex)
        val sasB = PeerChannelCrypto.computeSafetyCode(bobPub, alicePub, bobProfile.publicKeyHex, aliceProfile.publicKeyHex)
        assertEquals(sasA, sasB)
        assertTrue("Safety code must match XXX XXX format", Regex("^\\d{3} \\d{3}$").matches(sasA))
    }

    @Test
    fun networkSettingsRejectsPlaintextRemoteRelayButAllowsWssAndLocal() {
        assertFalse(NetworkSettings.isInsecureRemoteRelayUrl("wss://competitive-words-signaling.fly.dev/ws"))
        assertFalse(NetworkSettings.isInsecureRemoteRelayUrl("ws://127.0.0.1:8080/ws"))
        assertFalse(NetworkSettings.isInsecureRemoteRelayUrl("ws://localhost:8080/ws"))
        assertFalse(NetworkSettings.isInsecureRemoteRelayUrl("ws://[::1]:8080/ws"))
        // Non-loopback LAN ws:// is rejected to stay aligned with network_security_config.xml
        assertTrue(NetworkSettings.isInsecureRemoteRelayUrl("ws://192.168.1.42:8080/ws"))
        // Embedded credentials in URI userInfo must be rejected
        assertTrue(NetworkSettings.isInsecureRemoteRelayUrl("ws://user:pass@localhost:8080/ws"))
        assertTrue(NetworkSettings.isInsecureRemoteRelayUrl("wss://user:pass@competitive-words-signaling.fly.dev/ws"))
        assertTrue(NetworkSettings.isInsecureRemoteRelayUrl("ws://evil.example.com/ws"))
        assertTrue(NetworkSettings.isInsecureRemoteRelayUrl("http://competitive-words-signaling.fly.dev/ws"))
    }

    @Test
    fun localStorageRefusesToOverwriteUnreadableSecretsAndDerivesAuthoritativePublicKey() {
        val tempRoot = Files.createTempDirectory("cw-sec-failclosed").toFile()
        val secretsDir = File(tempRoot, "cw_secrets")
        val dataDir = File(tempRoot, "competitive_words")
        try {
            secretsDir.mkdirs()
            dataDir.mkdirs()
            val corruptedPayload = "aks1:corrupted-unreadable-ciphertext"
            val secretsFile = File(secretsDir, "device_secrets.enc")
            secretsFile.writeText(corruptedPayload)

            val repo = LocalStorageRepository(dataDir, secretsDir)
            val profile = Ed25519.createProfile("Protected")
            var threw = false
            try {
                repo.saveProfile(profile)
            } catch (_: IllegalStateException) {
                threw = true
            }
            assertTrue("Saving must fail closed when existing secrets file cannot be decrypted", threw)
            assertEquals(corruptedPayload, secretsFile.readText())

            // Clean repository: tampered publicKeyHex on disk must be re-derived from privateKeyHex
            secretsFile.delete()
            val realProfile = Ed25519.createProfile("Authoritative")
            repo.saveProfile(realProfile)
            val tamperedJson = JSONObject(File(dataDir, "player_profile.json").readText()).apply {
                put("publicKeyHex", "00".repeat(32))
            }
            File(dataDir, "player_profile.json").writeText(tamperedJson.toString(2))
            val reloaded = repo.loadOrCreateProfile()
            assertEquals(realProfile.publicKeyHex, reloaded.publicKeyHex)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun nearbyAuthDigitsSignVerifyRelayAadAndStrictStunParsing() {
        val alice = Ed25519.createProfile("Alice")
        val bob = Ed25519.createProfile("Bob")
        val sig = NearbyConnectionsTransport.signAuthDigits(alice.privateKeyHex, alice.publicKeyHex, "4821")
        assertNotNull(sig)
        assertTrue(NearbyConnectionsTransport.verifyAuthDigits(alice.publicKeyHex, "4821", sig!!))
        assertFalse(NearbyConnectionsTransport.verifyAuthDigits(alice.publicKeyHex, "9999", sig))
        assertFalse(NearbyConnectionsTransport.verifyAuthDigits(bob.publicKeyHex, "4821", sig))

        val aad1 = RemoteRelayTransport.relayDataAad(alice.publicKeyHex, bob.publicKeyHex, 1).toString(StandardCharsets.UTF_8)
        val aad2 = RemoteRelayTransport.relayDataAad(alice.publicKeyHex, bob.publicKeyHex, 2).toString(StandardCharsets.UTF_8)
        val aadRev = RemoteRelayTransport.relayDataAad(bob.publicKeyHex, alice.publicKeyHex, 1).toString(StandardCharsets.UTF_8)
        assertFalse(aad1 == aad2)
        assertFalse(aad1 == aadRev)

        assertEquals("stun.l.google.com" to 19302, DirectPeerLink.parseStunUrl("stun:stun.l.google.com:19302"))
        assertEquals("stun.l.google.com" to 3478, DirectPeerLink.parseStunUrl("stun:stun.l.google.com"))
        // stuns: must be rejected rather than silently downgraded to plaintext UDP
        assertNull(DirectPeerLink.parseStunUrl("stuns:stun.example.com:5349"))
        assertNull(DirectPeerLink.parseStunUrl("stun:user@stun.example.com:3478"))
        assertNull(DirectPeerLink.parseStunUrl("stun:stun.example.com:99999"))

        val lanAad1 = LanSocketTransport.lanFrameAad(alice.publicKeyHex, bob.publicKeyHex, 1L).toString(StandardCharsets.UTF_8)
        val lanAad2 = LanSocketTransport.lanFrameAad(alice.publicKeyHex, bob.publicKeyHex, 2L).toString(StandardCharsets.UTF_8)
        val lanAadRev = LanSocketTransport.lanFrameAad(bob.publicKeyHex, alice.publicKeyHex, 1L).toString(StandardCharsets.UTF_8)
        assertFalse(lanAad1 == lanAad2)
        assertFalse(lanAad1 == lanAadRev)
    }

    @Test
    fun cloudBackupExcludesDeviceSecretsAndRestoresWithoutOverwritingLocalKey() {
        val tempRoot = Files.createTempDirectory("cw-sec-cloudbak").toFile()
        try {
            val srcRepo = LocalStorageRepository(File(tempRoot, "src_data"), File(tempRoot, "src_sec"))
            val srcProfile = Ed25519.createProfile("CloudPlayer")
            srcRepo.saveProfile(srcProfile)
            srcRepo.saveNetworkSettings(
                NetworkSettings(
                    turnUrl = "turns:turn.example.com:5349",
                    turnUsername = "alice",
                    turnCredential = "secret-turn-pass"
                )
            )

            val cloudJson = srcRepo.exportBackupJson(includeDeviceSecrets = false)
            assertFalse("Cloud backup must not contain Ed25519 private key", cloudJson.contains(srcProfile.privateKeyHex))
            assertFalse("Cloud backup must not contain TURN credential", cloudJson.contains("secret-turn-pass"))

            // Restoring a secret-free cloud backup on a new device preserves the destination device's own keypair
            val dstRepo = LocalStorageRepository(File(tempRoot, "dst_data"), File(tempRoot, "dst_sec"))
            val dstOriginal = dstRepo.loadOrCreateProfile("OldName")
            val res = dstRepo.importBackupJson(cloudJson)
            assertTrue(res.isSuccess)
            val dstAfter = dstRepo.loadOrCreateProfile()
            assertEquals("CloudPlayer", dstAfter.displayName)
            assertEquals(dstOriginal.privateKeyHex, dstAfter.privateKeyHex)
            assertEquals(dstOriginal.publicKeyHex, dstAfter.publicKeyHex)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun localWebHostEnforcesHostOriginCspPayloadLimitsAndPinLockout() {
        val ruleset = Ruleset.classic()
        val version = AtomicLong(1L)
        val lobbySeats = listOf(PlayerSeat(0, "host-pk", "SecretHostName", PlayerKind.HUMAN))
        val bridge = object : WebHostBridge {
            override fun currentStateVersion(): Long = version.get()
            override fun currentLobbySnapshot() = WebLobbySnapshot("SecretHostName", ruleset.name, 15, 15, "Flat", lobbySeats)
            override fun currentMatchState(): MatchState? = null
            override fun currentAiCommentary(): AiCommentaryMessage? = null
            override fun requiredJoinPin(): String = "9137"
            override fun joinBrowserPlayer(displayName: String, existingToken: String?) =
                WebJoinResult(true, token = "tok-ok", seatIndex = 1, displayName = displayName)
            override fun resolveSeatForToken(token: String) = if (token == "tok-ok") 1 to "Guest" else null
            override fun previewBrowserPlay(token: String, placements: List<TilePlacementInput>, chosenLoopStarts: Map<String, Int>) =
                MatchEngine.MovePreviewResult.Invalid("No match")
            override fun submitBrowserPlay(token: String, placements: List<TilePlacementInput>, chosenLoopStarts: Map<String, Int>) =
                WebActionResult(false)
            override fun submitBrowserSwap(token: String, tileIds: List<Int>) = WebActionResult(false)
            override fun submitBrowserPass(token: String) = WebActionResult(false)
            override fun submitBrowserOverride(token: String, word: String, isBan: Boolean) = WebActionResult(false)
            override fun inspectPlayedTile(coord: Coord): PlayedTileInspection? = null
        }

        val server = LocalWebHostServer({ "<html>ok</html>".toByteArray() }, bridge)
        val started = CountDownLatch(1)
        var boundPort = -1
        server.start(0, InetAddress.getLoopbackAddress(), onStarted = { p, _ -> boundPort = p; started.countDown() })
        assertTrue(started.await(5, TimeUnit.SECONDS))
        try {
            // 1. CSP present, wildcard CORS absent, and unauthenticated /api/info redacts host/player names
            val (infoStatus, infoHeaders, infoBody) = rawHttp(
                boundPort,
                "GET /api/info HTTP/1.1\r\nHost: 127.0.0.1:$boundPort\r\n\r\n"
            )
            assertEquals(200, infoStatus)
            assertNotNull("Expected Content-Security-Policy header", infoHeaders["content-security-policy"])
            assertNull("Wildcard Access-Control-Allow-Origin must be removed", infoHeaders["access-control-allow-origin"])
            assertFalse("Unauthenticated /api/info must redact player names when PIN is active", infoBody.contains("SecretHostName"))

            // 2. DNS rebinding defense: non-local Host header rejected with 403
            val (rebindStatus, _, _) = rawHttp(
                boundPort,
                "GET /api/info HTTP/1.1\r\nHost: attacker.example.com:$boundPort\r\n\r\n"
            )
            assertEquals(403, rebindStatus)

            // 3. CSRF defense: cross-origin Origin header on /api/* rejected with 403
            val (csrfStatus, _, _) = rawHttp(
                boundPort,
                "POST /api/join HTTP/1.1\r\nHost: 127.0.0.1:$boundPort\r\nOrigin: https://evil.example.com\r\nContent-Length: 2\r\n\r\n{}"
            )
            assertEquals(403, csrfStatus)

            // 4. Oversized Content-Length rejected with 413 Payload Too Large
            val (tooLargeStatus, _, _) = rawHttp(
                boundPort,
                "POST /api/join HTTP/1.1\r\nHost: 127.0.0.1:$boundPort\r\nContent-Length: 500000\r\n\r\n"
            )
            assertEquals(413, tooLargeStatus)

            // 5. Per-IP PIN brute-force lockout: 5 wrong PINs -> 6th attempt returns 429 Too Many Requests
            repeat(5) {
                val (s, _, _) = rawHttp(
                    boundPort,
                    "POST /api/join HTTP/1.1\r\nHost: 127.0.0.1:$boundPort\r\nContent-Type: application/json\r\nContent-Length: 27\r\n\r\n{\"name\":\"Eve\",\"pin\":\"0000\"}"
                )
                assertEquals(403, s)
            }
            val (lockedStatus, _, _) = rawHttp(
                boundPort,
                "POST /api/join HTTP/1.1\r\nHost: 127.0.0.1:$boundPort\r\nContent-Type: application/json\r\nContent-Length: 27\r\n\r\n{\"name\":\"Eve\",\"pin\":\"9137\"}"
            )
            assertEquals(429, lockedStatus)

            // 6. X-CW-Token header unlocks /api/info with full names
            val (authedStatus, _, authedBody) = rawHttp(
                boundPort,
                "GET /api/info HTTP/1.1\r\nHost: 127.0.0.1:$boundPort\r\nX-CW-Token: tok-ok\r\n\r\n"
            )
            assertEquals(200, authedStatus)
            assertTrue(authedBody.contains("SecretHostName"))

            // 7. Malformed JSON on POST /api/play returns 400 Bad Request cleanly (not 500)
            val (badJsonStatus, _, _) = rawHttp(
                boundPort,
                "POST /api/play HTTP/1.1\r\nHost: 127.0.0.1:$boundPort\r\nX-CW-Token: tok-ok\r\nContent-Type: application/json\r\nContent-Length: 10\r\n\r\n{bad-json!"
            )
            assertEquals(400, badJsonStatus)
        } finally {
            server.stop()
        }
    }

    @Test
    fun nfcHcePayloadStoreValidatesAidAndAutoExpires() {
        var now = 1_000_000L
        NfcHcePayloadStore.clockMs = { now }
        try {
            NfcHcePayloadStore.setPayloadText("CWJ2:TEST_INVITE", ttlMs = 120_000L)
            assertEquals("CWJ2:TEST_INVITE", NfcHcePayloadStore.activePayload.toString(StandardCharsets.UTF_8))

            // Exact SELECT AID APDU must match
            val validSelect = byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, NfcHcePayloadStore.AID_BYTES.size.toByte()) +
                NfcHcePayloadStore.AID_BYTES
            assertTrue(NfcHcePayloadStore.matchesSelectAidApdu(validSelect))

            // Mismatched AID must be rejected
            val wrongAid = NfcHcePayloadStore.AID_BYTES.copyOf().apply { this[lastIndex] = 0x99.toByte() }
            val invalidSelect = byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, wrongAid.size.toByte()) + wrongAid
            assertFalse(NfcHcePayloadStore.matchesSelectAidApdu(invalidSelect))

            // Advancing clock past TTL auto-clears the payload
            now += 120_001L
            assertEquals(0, NfcHcePayloadStore.activePayload.size)
        } finally {
            NfcHcePayloadStore.clear()
            NfcHcePayloadStore.clockMs = { System.currentTimeMillis() }
        }
    }

    @Test
    fun turnTransferCoordinatorRejectsStaleReplaysAndEd25519SeatHijacking() {
        val coordinator = TurnTransferCoordinator()
        val alice = Ed25519.createProfile("Alice")
        val bob = Ed25519.createProfile("Bob")
        val mallory = Ed25519.createProfile("Mallory")
        val ruleset = Ruleset.classic()
        val board = Board(
            width = ruleset.boardWidth,
            height = ruleset.boardHeight,
            topology = ruleset.topology,
            startZone = StartZone.forDimensions(ruleset.boardWidth, ruleset.boardHeight),
            bonusSquares = emptyMap()
        )
        val seats = listOf(
            PlayerSeat(0, alice.publicKeyHex, alice.displayName, PlayerKind.HUMAN),
            PlayerSeat(1, bob.publicKeyHex, bob.displayName, PlayerKind.HUMAN)
        )
        val activeMatch = MatchState(
            matchId = "match-replay-guard",
            ruleset = ruleset,
            board = board,
            seats = seats,
            scores = mapOf(0 to 12, 1 to 18),
            racks = mapOf(0 to emptyList(), 1 to emptyList()),
            rackCounts = mapOf(0 to 7, 1 to 7),
            remainingBagCount = 60,
            activeSeatIndex = 0,
            turnNumber = 5,
            consecutiveScorelessTurns = 0,
            status = MatchStatus.IN_PROGRESS
        )

        // 1. Stale turn (turn 4 < 5) and exact replay (turn 5 == 5 while still in progress) must be rejected
        assertTrue(
            coordinator.validateIncomingTurnPacket(activeMatch.copy(turnNumber = 4), activeMatch, 5)
                is TurnTransferCoordinator.TurnImportValidationResult.Rejected
        )
        assertTrue(
            coordinator.validateIncomingTurnPacket(activeMatch.copy(turnNumber = 5), activeMatch, 5)
                is TurnTransferCoordinator.TurnImportValidationResult.Rejected
        )

        // 2. Finishing transition on same turn number is allowed
        assertEquals(
            TurnTransferCoordinator.TurnImportValidationResult.Accepted,
            coordinator.validateIncomingTurnPacket(
                activeMatch.copy(turnNumber = 5, status = MatchStatus.FINISHED),
                activeMatch,
                5
            )
        )

        // 3. Newer turn with an unauthorized Ed25519 seat swap must be rejected
        val hijackedSeats = listOf(
            PlayerSeat(0, alice.publicKeyHex, alice.displayName, PlayerKind.HUMAN),
            PlayerSeat(1, mallory.publicKeyHex, "Mallory", PlayerKind.HUMAN)
        )
        assertTrue(
            coordinator.validateIncomingTurnPacket(
                activeMatch.copy(turnNumber = 6, seats = hijackedSeats),
                activeMatch,
                5
            ) is TurnTransferCoordinator.TurnImportValidationResult.Rejected
        )

        // 4. Legitimate newer turn with intact seats is accepted
        assertEquals(
            TurnTransferCoordinator.TurnImportValidationResult.Accepted,
            coordinator.validateIncomingTurnPacket(activeMatch.copy(turnNumber = 6), activeMatch, 5)
        )
    }

    @Test
    fun directPeerLinkDirectionalAadPreventsReflectionAttacks() {
        val aliceKp = PeerChannelCrypto.generateEphemeralKeyPair()
        val bobKp = PeerChannelCrypto.generateEphemeralKeyPair()
        val key = PeerChannelCrypto.deriveSharedAesKey(
            localPrivateKey = aliceKp.private,
            remotePublicKeyEncoded = PeerChannelCrypto.encodePublicKey(bobKp),
            peerIdA = "alice-id",
            peerIdB = "bob-id"
        )

        val tcpForward = DirectPeerLink.directTcpAad("alice-id", "bob-id")
        val tcpReverse = DirectPeerLink.directTcpAad("bob-id", "alice-id")
        val udpForward = DirectPeerLink.directUdpAad("alice-id", "bob-id")
        val udpReverse = DirectPeerLink.directUdpAad("bob-id", "alice-id")

        assertFalse(tcpForward.contentEquals(tcpReverse))
        assertFalse(udpForward.contentEquals(udpReverse))
        assertFalse(tcpForward.contentEquals(udpForward))

        val payload = "HELLO:alice-id:nonce123".toByteArray(StandardCharsets.UTF_8)
        val encryptedTcp = PeerChannelCrypto.encrypt(key, payload, tcpForward)
        assertEquals("HELLO:alice-id:nonce123", PeerChannelCrypto.decrypt(key, encryptedTcp, tcpForward).toString(StandardCharsets.UTF_8))

        // Reflecting Alice's ciphertext back to Alice (which decrypts using bob->alice AAD) must fail AEAD auth
        var reflectedFailed = false
        try {
            PeerChannelCrypto.decrypt(key, encryptedTcp, tcpReverse)
        } catch (_: Exception) {
            reflectedFailed = true
        }
        assertTrue("Reflected direct TCP ciphertext must fail authentication", reflectedFailed)
    }

    @Test
    fun localWebHostLongPollCapLeavesWorkersAvailableForGameplayApi() {
        val ruleset = Ruleset.classic()
        val version = AtomicLong(1L)
        val lobbySeats = listOf(PlayerSeat(0, "host-pk", "Host", PlayerKind.HUMAN))
        val bridge = object : WebHostBridge {
            override fun currentStateVersion(): Long = version.get()
            override fun currentLobbySnapshot() = WebLobbySnapshot("Host", ruleset.name, 15, 15, "Flat", lobbySeats)
            override fun currentMatchState(): MatchState? = null
            override fun currentAiCommentary(): AiCommentaryMessage? = null
            override fun joinBrowserPlayer(displayName: String, existingToken: String?) =
                WebJoinResult(true, token = "tok-ok", seatIndex = 1, displayName = displayName)
            override fun resolveSeatForToken(token: String) = if (token == "tok-ok") 1 to "Guest" else null
            override fun previewBrowserPlay(token: String, placements: List<TilePlacementInput>, chosenLoopStarts: Map<String, Int>) =
                MatchEngine.MovePreviewResult.Invalid("No match")
            override fun submitBrowserPlay(token: String, placements: List<TilePlacementInput>, chosenLoopStarts: Map<String, Int>) =
                WebActionResult(false)
            override fun submitBrowserSwap(token: String, tileIds: List<Int>) = WebActionResult(false)
            override fun submitBrowserPass(token: String) = WebActionResult(false)
            override fun submitBrowserOverride(token: String, word: String, isBan: Boolean) = WebActionResult(false)
            override fun inspectPlayedTile(coord: Coord): PlayedTileInspection? = null
        }

        val server = LocalWebHostServer({ "<html>ok</html>".toByteArray() }, bridge)
        val started = CountDownLatch(1)
        var boundPort = -1
        server.start(0, InetAddress.getLoopbackAddress(), onStarted = { p, _ -> boundPort = p; started.countDown() })
        assertTrue(started.await(5, TimeUnit.SECONDS))
        val pollThreads = mutableListOf<Thread>()
        try {
            // Flood 18 concurrent long-polls (exceeding MAX_CONCURRENT_LONG_POLLS = 16)
            val excessReturnedImmediately = CountDownLatch(2)
            repeat(18) {
                val t = Thread {
                    runCatching {
                        val (status, _, _) = rawHttp(
                            boundPort,
                            "GET /api/state?version=1&waitMs=5000 HTTP/1.1\r\nHost: 127.0.0.1:$boundPort\r\n\r\n"
                        )
                        if (status == 200) excessReturnedImmediately.countDown()
                    }
                }.apply { isDaemon = true; start() }
                pollThreads.add(t)
            }
            // The 2 excess long-polls beyond the 16 cap must return immediately without blocking for 5 seconds
            assertTrue(
                "Excess long-polls beyond cap should return immediately instead of starving workers",
                excessReturnedImmediately.await(2, TimeUnit.SECONDS)
            )
            // Gameplay/info endpoints remain immediately responsive while 16 long-polls are parked
            val (infoStatus, _, _) = rawHttp(
                boundPort,
                "GET /api/info HTTP/1.1\r\nHost: 127.0.0.1:$boundPort\r\n\r\n"
            )
            assertEquals(200, infoStatus)
        } finally {
            server.stop()
            pollThreads.forEach { it.join(1000) }
        }
    }

    private fun rawHttp(port: Int, request: String): Triple<Int, Map<String, String>, String> {
        Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 5_000
            val out = OutputStreamWriter(sock.getOutputStream(), StandardCharsets.ISO_8859_1)
            out.write(request)
            out.flush()
            val raw = sock.getInputStream().readBytes().toString(StandardCharsets.UTF_8)
            val splitIdx = raw.indexOf("\r\n\r\n")
            val head = if (splitIdx >= 0) raw.substring(0, splitIdx) else raw
            val body = if (splitIdx >= 0) raw.substring(splitIdx + 4) else ""
            val lines = head.split("\r\n")
            val status = lines.firstOrNull()?.split(" ")?.getOrNull(1)?.toIntOrNull() ?: -1
            val headers = LinkedHashMap<String, String>()
            for (i in 1 until lines.size) {
                val c = lines[i].indexOf(':')
                if (c > 0) {
                    headers[lines[i].substring(0, c).trim().lowercase()] = lines[i].substring(c + 1).trim()
                }
            }
            return Triple(status, headers, body)
        }
    }
}
