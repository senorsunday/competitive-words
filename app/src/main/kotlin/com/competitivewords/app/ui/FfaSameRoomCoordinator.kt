package com.competitivewords.app.ui

import android.app.Application
import com.competitivewords.app.R
import com.competitivewords.app.firebase.FreeForAllSessionCodec
import com.competitivewords.app.network.LanSocketTransport
import com.competitivewords.app.network.LocalWebHostServer
import com.competitivewords.app.network.NearbyConnectionsTransport
import com.competitivewords.app.network.UsbDirectTransport
import com.competitivewords.app.network.WebActionResult
import com.competitivewords.app.network.WebHostBridge
import com.competitivewords.app.network.WebJoinResult
import com.competitivewords.app.network.WebLobbySnapshot
import com.competitivewords.core.ai.AiCommentaryMessage
import com.competitivewords.core.engine.FreeForAllEngine
import com.competitivewords.core.engine.FreeForAllEngine.FreeForAllSession
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.PlayedTileInspection
import com.competitivewords.core.engine.TileInspector
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.BlankExchange
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.TilePlacementInput
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import com.competitivewords.core.protocol.SameRoomGame
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class FfaSameRoomTransport {
    LAN_WIFI,
    LOCAL_WEB_HOST,
    NEARBY_OFFLINE,
    USB_DIRECT
}

data class FfaSameRoomPlayer(
    val playerId: String,
    val displayName: String,
    val isHost: Boolean = false
)

data class DiscoveredLanRoom(
    val serviceName: String,
    val host: String,
    val port: Int
)

data class FfaSameRoomState(
    val transport: FfaSameRoomTransport = FfaSameRoomTransport.LAN_WIFI,
    val isActive: Boolean = false,
    val isHost: Boolean = false,
    val roomId: String = "",
    val hostPeerId: String = "",
    val hostAddressDisplay: String = "",
    val webHostUrls: List<String> = emptyList(),
    val webHostRequirePin: Boolean = false,
    val webHostJoinPin: String = "",
    val growingBoard: Boolean = false,
    val boardSizeOverride: Int? = 11,
    val maxPlayers: Int = 4,
    val players: List<FfaSameRoomPlayer> = emptyList(),
    val discoveredLanRooms: List<DiscoveredLanRoom> = emptyList(),
    val discoveredNearbyEndpoints: List<Pair<String, String>> = emptyList(),
    val isDiscovering: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null
) {
    fun isGuest(): Boolean = isActive && !isHost
}

/**
 * Coordinates all real-time **Same-Room Multiplayer** transports for Free-for-All:
 * - **LAN Wi-Fi** ([LanSocketTransport]: encrypted TCP + NSD discovery + direct IP:Port)
 * - **Local Web Host** ([LocalWebHostServer]: join from any browser on the same Wi-Fi, turnless live sync)
 * - **Nearby Offline** ([NearbyConnectionsTransport]: Bluetooth + Wi-Fi Direct, zero router/internet)
 * - **USB Direct** ([UsbDirectTransport]: USB-C tethered TCP / USB Accessory, zero Wi-Fi/internet)
 *
 * The host holds the authoritative [FreeForAllSession] and serializes concurrent moves from all
 * players (local host, P2P peers, and web browsers) with immediate conflict reconciliation.
 */
internal class FfaSameRoomCoordinator(
    private val application: Application,
    private val localPeerIdProvider: () -> String,
    private val localPrivateKeyProvider: () -> String?,
    private val displayNameProvider: () -> String,
    private val activeRulesetProvider: () -> Ruleset,
    private val activeLangCodeProvider: () -> String,
    private val boardThemeNameProvider: () -> String,
    private val tileThemeNameProvider: () -> String,
    private val activeLexiconProvider: () -> CompositeLexicon?,
    private val currentSessionProvider: () -> FreeForAllSession?,
    private val stopClassicWebHost: () -> Unit,
    private val onStateChanged: (FfaSameRoomState) -> Unit,
    private val onIncomingSession: (FreeForAllSession) -> Unit,
    private val onHostActionRequest: (fromPeerId: String, req: PeerMessage.FfaActionRequest) -> Unit,
    private val onGuestActionResponse: (PeerMessage.FfaActionResponse) -> Unit,
    private val onBrowserPlay: (seatIndex: Int, placements: List<TilePlacementInput>, blankExchanges: List<BlankExchange>) -> WebActionResult,
    private val onBrowserSwap: (seatIndex: Int, tileIds: List<Int>) -> WebActionResult
) {
    private val stateLock = Any()
    private val pinRng = SecureRandom()
    private val webHostLifecycle = WebHostLifecycleCoordinator(application)
    private val webTokenToPlayerId = ConcurrentHashMap<String, String>()

    @Volatile private var state: FfaSameRoomState = FfaSameRoomState()

    // Set while a match is being created from a captured roster: new players are turned away (the
    // match would have no seat for them) until the session is installed or startup fails.
    // Reconnects for players already in the lobby or match stay open. Guarded by [stateLock].
    private var admissionClosed = false

    /** Captures the lobby roster for a new match and closes admission in the same step. */
    fun captureRosterAndCloseAdmission(): List<FfaSameRoomPlayer> = synchronized(stateLock) {
        admissionClosed = true
        state.players
    }

    /** Reopens admission once the started session is installed (it then decides) or startup failed. */
    fun reopenAdmission() {
        synchronized(stateLock) { admissionClosed = false }
    }
    @Volatile private var lanTransport: LanSocketTransport? = null
    @Volatile private var nearbyTransport: NearbyConnectionsTransport? = null
    @Volatile private var usbTransport: UsbDirectTransport? = null
    @Volatile private var activePeerTransport: PeerTransport? = null

    fun currentState(): FfaSameRoomState = state

    /**
     * A host that failed to start goes back to setup with its error showing. Only the transport
     * that failed is torn down: a newer attempt that replaced it is left alone.
     */
    private fun failHostAttempt(failed: PeerTransport, error: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            if (activePeerTransport !== failed) return@post
            stopAll(preserveTransport = true)
            updateState { it.copy(errorMessage = error) }
        }
    }

    private fun updateState(transform: (FfaSameRoomState) -> FfaSameRoomState) {
        val next = synchronized(stateLock) {
            val updated = transform(state)
            state = updated
            updated
        }
        onStateChanged(next)
    }

    fun selectTransport(transport: FfaSameRoomTransport) {
        if (state.isActive) return
        updateState {
            it.copy(
                transport = transport,
                errorMessage = null,
                statusMessage = null
            )
        }
    }

    fun setWebHostRequirePin(requirePin: Boolean) {
        updateState { prev ->
            val nextPin = if (requirePin) {
                prev.webHostJoinPin.ifBlank { generateFourDigitPin() }
            } else {
                ""
            }
            prev.copy(webHostRequirePin = requirePin, webHostJoinPin = nextPin)
        }
        if (state.isActive && state.transport == FfaSameRoomTransport.LOCAL_WEB_HOST) {
            webHostLifecycle.bumpStateVersion()
        }
    }

    fun regenerateWebHostPin() {
        if (!state.webHostRequirePin) return
        updateState { it.copy(webHostJoinPin = generateFourDigitPin()) }
        if (state.isActive && state.transport == FfaSameRoomTransport.LOCAL_WEB_HOST) {
            webHostLifecycle.bumpStateVersion()
        }
    }

    // ---- LAN Wi-Fi ----

    fun startLanHost(maxPlayers: Int, growingBoard: Boolean, boardSizeOverride: Int?) {
        stopAll(preserveTransport = true)
        val localId = localPeerIdProvider()
        val hostName = displayNameProvider().ifBlank { "Host" }
        val roomId = "ffa-lan-${UUID.randomUUID().toString().take(8)}"
        val transport = LanSocketTransport(
            context = application,
            localPeerId = localId,
            displayName = "FFA-$hostName",
            localPrivateKeyHex = localPrivateKeyProvider()
        )
        lanTransport = transport
        activePeerTransport = transport
        attachPeerCallbacks(transport, isHost = true)

        updateState {
            it.copy(
                transport = FfaSameRoomTransport.LAN_WIFI,
                isActive = true,
                isHost = true,
                roomId = roomId,
                hostPeerId = localId,
                hostAddressDisplay = "",
                growingBoard = growingBoard,
                boardSizeOverride = boardSizeOverride,
                maxPlayers = maxPlayers.coerceIn(2, 4),
                players = listOf(FfaSameRoomPlayer(localId, hostName, isHost = true)),
                discoveredLanRooms = emptyList(),
                isDiscovering = false,
                statusMessage = null,
                errorMessage = null
            )
        }

        transport.startHosting(
            onStarted = { port ->
                val ip = resolveLocalIpv4Address() ?: "127.0.0.1"
                updateState {
                    it.copy(
                        hostAddressDisplay = "$ip:$port",
                        statusMessage = "$ip:$port",
                        errorMessage = null
                    )
                }
            },
            onError = { err -> failHostAttempt(transport, err) },
            onDiscoveryFailed = { port ->
                val ip = resolveLocalIpv4Address() ?: "127.0.0.1"
                updateState {
                    it.copy(errorMessage = application.getString(R.string.lan_discovery_failed, "$ip:$port"))
                }
            }
        )
    }

    fun startLanDiscovery() {
        stopAll(preserveTransport = true)
        val localId = localPeerIdProvider()
        val name = displayNameProvider().ifBlank { "Player" }
        val transport = LanSocketTransport(
            context = application,
            localPeerId = localId,
            displayName = name,
            localPrivateKeyHex = localPrivateKeyProvider()
        )
        lanTransport = transport
        activePeerTransport = transport
        attachPeerCallbacks(transport, isHost = false)

        updateState {
            it.copy(
                transport = FfaSameRoomTransport.LAN_WIFI,
                isActive = false,
                isHost = false,
                discoveredLanRooms = emptyList(),
                isDiscovering = true,
                errorMessage = null,
                statusMessage = null
            )
        }

        transport.startDiscovery(
            onLobbyFound = { found ->
                val ip = found.host.hostAddress ?: return@startDiscovery
                val entry = DiscoveredLanRoom(found.serviceName, ip, found.port)
                updateState { prev ->
                    val merged = (prev.discoveredLanRooms + entry)
                        .distinctBy { "${it.host}:${it.port}" }
                    prev.copy(discoveredLanRooms = merged)
                }
            },
            onError = { err ->
                updateState { it.copy(isDiscovering = false, errorMessage = err) }
            }
        )
    }

    fun connectToLanHost(host: String, port: Int) {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty() || port !in 1..65535 || !LocalWebHostServer.isStrictLocalIpOrLoopback(cleanHost)) {
            updateState { it.copy(errorMessage = "Enter a valid local IP and port (e.g. 192.168.1.12:41234).") }
            return
        }
        val existing = lanTransport
        val transport = if (existing != null && !state.isHost) {
            existing
        } else {
            stopAll(preserveTransport = true)
            val created = LanSocketTransport(
                context = application,
                localPeerId = localPeerIdProvider(),
                displayName = displayNameProvider().ifBlank { "Player" },
                localPrivateKeyHex = localPrivateKeyProvider()
            )
            lanTransport = created
            activePeerTransport = created
            attachPeerCallbacks(created, isHost = false)
            created
        }
        updateState {
            it.copy(
                transport = FfaSameRoomTransport.LAN_WIFI,
                isHost = false,
                hostAddressDisplay = "$cleanHost:$port",
                statusMessage = "$cleanHost:$port",
                errorMessage = null
            )
        }
        transport.connectToHost(cleanHost, port) { err ->
            updateState { it.copy(errorMessage = err) }
        }
    }

    // ---- Local Web Host (Same Wi-Fi Browser Join) ----

    fun startLocalWebHost(maxPlayers: Int, growingBoard: Boolean, boardSizeOverride: Int?) {
        stopAll(preserveTransport = true)
        stopClassicWebHost()
        val localId = localPeerIdProvider()
        val hostName = displayNameProvider().ifBlank { "Host" }
        val roomId = "ffa-web-${UUID.randomUUID().toString().take(8)}"
        val pinNeeded = state.webHostRequirePin
        val pinValue = if (pinNeeded) state.webHostJoinPin.ifBlank { generateFourDigitPin() } else ""

        updateState {
            it.copy(
                transport = FfaSameRoomTransport.LOCAL_WEB_HOST,
                isActive = true,
                isHost = true,
                roomId = roomId,
                hostPeerId = localId,
                webHostRequirePin = pinNeeded,
                webHostJoinPin = pinValue,
                growingBoard = growingBoard,
                boardSizeOverride = boardSizeOverride,
                maxPlayers = maxPlayers.coerceIn(2, 4),
                players = listOf(FfaSameRoomPlayer(localId, hostName, isHost = true)),
                errorMessage = null,
                statusMessage = null
            )
        }

        webHostLifecycle.start(
            bridge = createFfaWebHostBridge(),
            onStopRequested = { stopAll(preserveTransport = true) },
            onLive = { urls, _ ->
                updateState {
                    it.copy(
                        webHostUrls = urls,
                        hostAddressDisplay = urls.firstOrNull().orEmpty(),
                        statusMessage = urls.firstOrNull(),
                        errorMessage = null
                    )
                }
            },
            onError = { err ->
                updateState { it.copy(isActive = false, webHostUrls = emptyList(), errorMessage = err) }
            }
        )
    }

    // ---- Nearby Offline (Bluetooth + Wi-Fi Direct) ----

    fun startNearbyHost(maxPlayers: Int, growingBoard: Boolean, boardSizeOverride: Int?) {
        stopAll(preserveTransport = true)
        val localId = localPeerIdProvider()
        val hostName = displayNameProvider().ifBlank { "Host" }
        val roomId = "ffa-nearby-${UUID.randomUUID().toString().take(8)}"
        val transport = NearbyConnectionsTransport(
            context = application,
            localPeerId = localId,
            displayName = "FFA · $hostName",
            localPrivateKeyHex = localPrivateKeyProvider()
        )
        nearbyTransport = transport
        activePeerTransport = transport
        attachPeerCallbacks(transport, isHost = true)

        updateState {
            it.copy(
                transport = FfaSameRoomTransport.NEARBY_OFFLINE,
                isActive = true,
                isHost = true,
                roomId = roomId,
                hostPeerId = localId,
                growingBoard = growingBoard,
                boardSizeOverride = boardSizeOverride,
                maxPlayers = maxPlayers.coerceIn(2, 4),
                players = listOf(FfaSameRoomPlayer(localId, hostName, isHost = true)),
                discoveredNearbyEndpoints = emptyList(),
                isDiscovering = false,
                errorMessage = null,
                statusMessage = null
            )
        }

        transport.startAdvertising { err -> failHostAttempt(transport, err) }
    }

    fun startNearbyDiscovery() {
        stopAll(preserveTransport = true)
        val localId = localPeerIdProvider()
        val name = displayNameProvider().ifBlank { "Player" }
        val transport = NearbyConnectionsTransport(
            context = application,
            localPeerId = localId,
            displayName = name,
            localPrivateKeyHex = localPrivateKeyProvider()
        )
        nearbyTransport = transport
        activePeerTransport = transport
        attachPeerCallbacks(transport, isHost = false)

        updateState {
            it.copy(
                transport = FfaSameRoomTransport.NEARBY_OFFLINE,
                isActive = false,
                isHost = false,
                discoveredNearbyEndpoints = emptyList(),
                isDiscovering = true,
                errorMessage = null,
                statusMessage = null
            )
        }

        transport.startDiscovery(
            onEndpointFound = { endpointId, endpointName ->
                updateState { prev ->
                    val merged = (prev.discoveredNearbyEndpoints + (endpointId to endpointName))
                        .distinctBy { it.first }
                    prev.copy(discoveredNearbyEndpoints = merged)
                }
            },
            onError = { err ->
                updateState { it.copy(isDiscovering = false, errorMessage = err) }
            }
        )
    }

    fun joinNearbyEndpoint(endpointId: String) {
        nearbyTransport?.requestConnection(endpointId) { err ->
            updateState { it.copy(errorMessage = err) }
        }
    }

    // ---- USB Direct ----

    fun startUsbHost(maxPlayers: Int, growingBoard: Boolean, boardSizeOverride: Int?) {
        stopAll(preserveTransport = true)
        val localId = localPeerIdProvider()
        val hostName = displayNameProvider().ifBlank { "Host" }
        val roomId = "ffa-usb-${UUID.randomUUID().toString().take(8)}"
        val transport = UsbDirectTransport(
            context = application,
            localPeerId = localId,
            displayName = hostName,
            localPrivateKeyHex = localPrivateKeyProvider(),
            onStatusUpdate = { msg -> updateState { it.copy(statusMessage = msg) } }
        )
        usbTransport = transport
        activePeerTransport = transport
        attachPeerCallbacks(transport, isHost = true)

        val ip = transport.detectUsbInterfaceIp() ?: resolveLocalIpv4Address() ?: "127.0.0.1"
        updateState {
            it.copy(
                transport = FfaSameRoomTransport.USB_DIRECT,
                isActive = true,
                isHost = true,
                roomId = roomId,
                hostPeerId = localId,
                hostAddressDisplay = "$ip:${UsbDirectTransport.DEFAULT_USB_TCP_PORT}",
                growingBoard = growingBoard,
                boardSizeOverride = boardSizeOverride,
                maxPlayers = maxPlayers.coerceIn(2, 4),
                players = listOf(FfaSameRoomPlayer(localId, hostName, isHost = true)),
                errorMessage = null
            )
        }

        runCatching { transport.startHost(UsbDirectTransport.DEFAULT_USB_TCP_PORT) }
            .onFailure { err -> failHostAttempt(transport, err.message ?: "USB Direct host failed") }
    }

    fun connectUsbHost(hostIp: String, requestedPort: Int = UsbDirectTransport.DEFAULT_USB_TCP_PORT) {
        // Accepts the "IP:port" the host's waiting card shows, as well as a bare address.
        val parsed = UsbDirectTransport.parseHostAndPort(hostIp, requestedPort)
        val cleanIp = parsed?.first.orEmpty()
        val port = parsed?.second ?: 0
        if (cleanIp.isEmpty() || port !in 1..65535 || !LocalWebHostServer.isStrictLocalIpOrLoopback(cleanIp)) {
            updateState { it.copy(errorMessage = "Enter a valid local USB or LAN IP address.") }
            return
        }
        stopAll(preserveTransport = true)
        val localId = localPeerIdProvider()
        val name = displayNameProvider().ifBlank { "Player" }
        val transport = UsbDirectTransport(
            context = application,
            localPeerId = localId,
            displayName = name,
            localPrivateKeyHex = localPrivateKeyProvider(),
            onStatusUpdate = { msg -> updateState { it.copy(statusMessage = msg) } }
        )
        usbTransport = transport
        activePeerTransport = transport
        attachPeerCallbacks(transport, isHost = false)

        updateState {
            it.copy(
                transport = FfaSameRoomTransport.USB_DIRECT,
                isActive = false,
                isHost = false,
                hostAddressDisplay = "$cleanIp:$port",
                errorMessage = null
            )
        }
        transport.connectToHost(cleanIp, port)
    }

    // ---- Session & Action Sync ----

    fun broadcastSession(session: FreeForAllSession) {
        val current = state
        if (!current.isActive || !current.isHost) return
        if (current.transport == FfaSameRoomTransport.LOCAL_WEB_HOST) {
            webHostLifecycle.bumpStateVersion()
        } else {
            val transport = activePeerTransport ?: return
            for (peerId in transport.connectedPeerIds()) {
                sendSnapshotToPeer(peerId, session)
            }
        }
    }

    fun sendSnapshotToPeer(peerId: String, session: FreeForAllSession) {
        val transport = activePeerTransport ?: return
        val recipientSeat = session.seats.firstOrNull { it.playerId == peerId }?.seatIndex ?: -1
        val json = FreeForAllSessionCodec.encodeForPeer(session, recipientSeatIndex = recipientSeat)
        transport.sendToPeer(
            peerId,
            PeerMessage.FfaSnapshotSync(
                sessionId = session.sessionId,
                boardVersion = session.boardVersion,
                snapshotJson = json
            )
        )
    }

    fun sendActionResponseToPeer(peerId: String, response: PeerMessage.FfaActionResponse) {
        activePeerTransport?.sendToPeer(peerId, response)
    }

    fun sendGuestActionRequest(request: PeerMessage.FfaActionRequest): Boolean {
        val current = state
        val transport = activePeerTransport ?: return false
        if (!current.isActive || current.isHost) return false
        val hostId = current.hostPeerId.takeIf { it.isNotBlank() }
        if (hostId != null) {
            transport.sendToPeer(hostId, request)
        } else {
            transport.broadcast(request)
        }
        return true
    }

    fun stopAll(preserveTransport: Boolean = false) {
        lanTransport?.stopAll()
        lanTransport = null
        nearbyTransport?.stopAll()
        nearbyTransport = null
        usbTransport?.stop()
        usbTransport = null
        activePeerTransport = null
        webHostLifecycle.stop()
        webTokenToPlayerId.clear()

        val keptTransport = if (preserveTransport) state.transport else FfaSameRoomTransport.LAN_WIFI
        val keptPinReq = state.webHostRequirePin
        val keptPin = state.webHostJoinPin
        updateState {
            FfaSameRoomState(
                transport = keptTransport,
                webHostRequirePin = keptPinReq,
                webHostJoinPin = keptPin
            )
        }
    }

    // ---- Internal Peer Callbacks ----

    private fun attachPeerCallbacks(transport: PeerTransport, isHost: Boolean) {
        transport.setConnectionListener { peerId, connected ->
            if (connected) {
                transport.sendToPeer(
                    peerId,
                    PeerMessage.LobbyHello(
                        peerId = localPeerIdProvider(),
                        displayName = displayNameProvider().ifBlank { "Player" },
                        lexiconChecksums = emptyMap(),
                        gameKind = SameRoomGame.FREE_FOR_ALL
                    )
                )
                if (isHost) {
                    val existingSession = currentSessionProvider()
                    if (existingSession != null && existingSession.seats.any { it.playerId == peerId }) {
                        sendSnapshotToPeer(peerId, existingSession)
                    } else {
                        broadcastLobbySync()
                    }
                }
            } else {
                if (isHost) {
                    val activeMatch = currentSessionProvider()
                    if (activeMatch == null) {
                        updateState { prev ->
                            prev.copy(players = prev.players.filterNot { it.playerId == peerId && !it.isHost })
                        }
                        broadcastLobbySync()
                    }
                } else if (peerId == state.hostPeerId) {
                    updateState { it.copy(errorMessage = "Disconnected from host.") }
                }
            }
        }

        transport.setMessageListener { fromPeerId, message ->
            val senderId = fromPeerId.trim()
            if (senderId.isEmpty()) return@setMessageListener
            when (message) {
                is PeerMessage.LobbyHello -> {
                    if (isHost) {
                        if (senderId == state.hostPeerId) return@setMessageListener
                        // Only guests of this game join (FFA and Growing Hard share discovery). A
                        // transport's own unlabeled hello is followed by the coordinator's labeled one.
                        if (message.gameKind != SameRoomGame.FREE_FOR_ALL) return@setMessageListener
                        val cleanName = Ruleset.sanitizeName(message.displayName).take(24).ifBlank { "Player" }
                        val activeMatch = currentSessionProvider()
                        if (activeMatch != null) {
                            if (activeMatch.seats.any { it.playerId == senderId }) {
                                sendSnapshotToPeer(senderId, activeMatch)
                            }
                            return@setMessageListener
                        }
                        updateState { prev ->
                            val existingIdx = prev.players.indexOfFirst { it.playerId == senderId }
                            val updatedPlayers = when {
                                existingIdx >= 0 -> prev.players.mapIndexed { idx, p ->
                                    if (idx == existingIdx) p.copy(displayName = cleanName) else p
                                }
                                admissionClosed -> prev.players
                                prev.players.size < prev.maxPlayers -> prev.players + FfaSameRoomPlayer(senderId, cleanName, isHost = false)
                                else -> prev.players
                            }
                            prev.copy(players = updatedPlayers, errorMessage = null)
                        }
                        broadcastLobbySync()
                    }
                }
                is PeerMessage.FfaLobbySync -> {
                    if (!isHost) {
                        val boundHost = state.hostPeerId
                        if (boundHost.isNotBlank() && senderId != boundHost) return@setMessageListener
                        if (message.gameKind != SameRoomGame.FREE_FOR_ALL) {
                            // A lobby for the other game: leave before joining its roster.
                            stopAll(preserveTransport = true)
                            updateState { it.copy(errorMessage = "That room is hosting Growing Board Hard Mode.") }
                            return@setMessageListener
                        }
                        val clampedMax = message.maxPlayers.coerceIn(2, 4)
                        val sanitizedPlayers = message.players.take(4).mapIndexed { idx, (pid, name) ->
                            val cleanPid = pid.trim().take(128)
                            val cleanPlayerName = Ruleset.sanitizeName(name).take(24).ifBlank { "Player" }
                            FfaSameRoomPlayer(cleanPid, cleanPlayerName, isHost = idx == 0 || cleanPid == senderId)
                        }
                        updateState { prev ->
                            prev.copy(
                                isActive = true,
                                isHost = false,
                                isDiscovering = false,
                                roomId = message.roomId.take(64),
                                hostPeerId = senderId,
                                growingBoard = message.growingBoard,
                                boardSizeOverride = message.boardSizeOverride?.coerceIn(7, 21),
                                maxPlayers = clampedMax,
                                players = sanitizedPlayers,
                                errorMessage = null
                            )
                        }
                    }
                }
                is PeerMessage.FfaSnapshotSync -> {
                    if (!isHost) {
                        val boundHost = state.hostPeerId
                        if (boundHost.isNotBlank() && senderId != boundHost) return@setMessageListener
                        if (message.snapshotJson.length > 350_000) return@setMessageListener
                        val decoded = FreeForAllSessionCodec.decode(message.snapshotJson, activeRulesetProvider())
                            ?: return@setMessageListener
                        onIncomingSession(decoded)
                    }
                }
                is PeerMessage.FfaActionRequest -> {
                    if (isHost) {
                        if (senderId == state.hostPeerId) return@setMessageListener
                        onHostActionRequest(senderId, message)
                    }
                }
                is PeerMessage.FfaActionResponse -> {
                    if (!isHost) {
                        val boundHost = state.hostPeerId
                        if (boundHost.isNotBlank() && senderId != boundHost) return@setMessageListener
                        onGuestActionResponse(message)
                    }
                }
                else -> Unit
            }
        }
    }

    private fun broadcastLobbySync() {
        val current = state
        val transport = activePeerTransport ?: return
        if (!current.isActive || !current.isHost) return
        transport.broadcast(
            PeerMessage.FfaLobbySync(
                roomId = current.roomId,
                hostPeerId = current.hostPeerId,
                hostName = current.players.firstOrNull()?.displayName ?: displayNameProvider(),
                growingBoard = current.growingBoard,
                boardSizeOverride = current.boardSizeOverride,
                maxPlayers = current.maxPlayers,
                players = current.players.map { it.playerId to it.displayName },
                started = currentSessionProvider() != null,
                gameKind = SameRoomGame.FREE_FOR_ALL
            )
        )
    }

    // ---- Embedded Local Web Host Bridge for Real-Time Free-for-All ----

    private fun createFfaWebHostBridge(): WebHostBridge = object : WebHostBridge {
        override fun currentStateVersion(): Long = webHostLifecycle.currentVersion

        override fun isSimultaneousTurnlessMode(): Boolean = true

        override fun currentLobbySnapshot(): WebLobbySnapshot {
            val s = state
            val base = activeRulesetProvider()
            val targetSize = when {
                s.growingBoard -> GrowingBoardEngine.INITIAL_BOARD_SIZE
                s.boardSizeOverride != null -> s.boardSizeOverride.coerceIn(7, 21)
                else -> base.boardWidth
            }
            val modeTag = if (s.growingBoard) "Growing" else "${targetSize}×${targetSize}"
            val seats = s.players.mapIndexed { idx, p ->
                PlayerSeat(idx, p.playerId, p.displayName, PlayerKind.HUMAN)
            }
            return WebLobbySnapshot(
                hostDisplayName = s.players.firstOrNull()?.displayName ?: displayNameProvider(),
                rulesetName = "Free-for-All · $modeTag",
                boardWidth = targetSize,
                boardHeight = targetSize,
                topologyLabel = "Free-for-All (No Turns)",
                seats = seats,
                hostLanguageCode = activeLangCodeProvider(),
                hostBoardTheme = boardThemeNameProvider(),
                hostTileTheme = tileThemeNameProvider(),
                allowReverseHorizontal = base.allowReverseHorizontal,
                allowReverseVertical = base.allowReverseVertical,
                doubleBidirectionalWords = base.isBidirectionalDoubleEffective(),
                triplePalindromeWords = base.isPalindromeTripleEffective()
            )
        }

        override fun currentMatchState(): MatchState? {
            val session = currentSessionProvider() ?: return null
            return FreeForAllEngine.asSyntheticMatchState(session, seatIndex = 0)
                .copy(
                    turnNumber = session.boardVersion,
                    endReason = session.endReason
                )
        }

        override fun currentAiCommentary(): AiCommentaryMessage? = null

        override fun requiredJoinPin(): String? {
            val s = state
            return if (s.webHostRequirePin && s.webHostJoinPin.isNotBlank()) s.webHostJoinPin else null
        }

        override fun joinBrowserPlayer(displayName: String, existingToken: String?): WebJoinResult {
            synchronized(stateLock) {
                val cleanName = Ruleset.sanitizeName(displayName).take(24).ifBlank { "Guest" }
                val session = currentSessionProvider()

                if (!existingToken.isNullOrBlank()) {
                    val existingPid = webTokenToPlayerId[existingToken]
                    if (existingPid != null) {
                        val inMatch = session?.seats?.firstOrNull { it.playerId == existingPid }
                        if (inMatch != null) {
                            return WebJoinResult(true, token = existingToken, seatIndex = inMatch.seatIndex, displayName = inMatch.displayName)
                        }
                        val lobbyIdx = state.players.indexOfFirst { it.playerId == existingPid }
                        if (lobbyIdx >= 0) {
                            updateState { prev ->
                                prev.copy(
                                    players = prev.players.mapIndexed { idx, p ->
                                        if (idx == lobbyIdx) p.copy(displayName = cleanName) else p
                                    }
                                )
                            }
                            webHostLifecycle.bumpStateVersion()
                            return WebJoinResult(true, token = existingToken, seatIndex = lobbyIdx, displayName = cleanName)
                        }
                    }
                }

                if (session != null && !session.isFinished) {
                    val byName = session.seats.firstOrNull {
                        it.playerId.startsWith("ffa-web-") && it.displayName.equals(cleanName, ignoreCase = true)
                    }
                    if (byName != null) {
                        val claimed = webTokenToPlayerId.values.any { it == byName.playerId }
                        // The room PIN is shared by everyone, so it can't prove ownership of a claimed seat.
                        // Only the seat's own token (handled above) may reconnect to it.
                        if (claimed) {
                            return WebJoinResult(false, error = "That seat is already active in another browser tab. Reopen the original tab to continue.")
                        }
                        webTokenToPlayerId.entries.removeIf { it.value == byName.playerId }
                        val newToken = UUID.randomUUID().toString()
                        webTokenToPlayerId[newToken] = byName.playerId
                        return WebJoinResult(true, token = newToken, seatIndex = byName.seatIndex, displayName = byName.displayName)
                    }
                    return WebJoinResult(false, error = "A Free-for-All match is already in progress.")
                }

                val current = state
                if (admissionClosed) {
                    return WebJoinResult(false, error = "The match is starting. Join the next one.")
                }
                if (current.players.size >= current.maxPlayers) {
                    return WebJoinResult(false, error = "Room is full (${current.players.size}/${current.maxPlayers}).")
                }
                val newToken = UUID.randomUUID().toString()
                val pid = "ffa-web-${newToken.take(8)}"
                webTokenToPlayerId[newToken] = pid
                val seatIdx = current.players.size
                updateState { prev ->
                    prev.copy(players = prev.players + FfaSameRoomPlayer(pid, cleanName, isHost = false))
                }
                webHostLifecycle.bumpStateVersion()
                return WebJoinResult(true, token = newToken, seatIndex = seatIdx, displayName = cleanName)
            }
        }

        override fun resolveSeatForToken(token: String): Pair<Int, String>? {
            val pid = webTokenToPlayerId[token] ?: return null
            val sessionSeat = currentSessionProvider()?.seats?.firstOrNull { it.playerId == pid }
            if (sessionSeat != null) return sessionSeat.seatIndex to sessionSeat.displayName
            val lobbyIdx = state.players.indexOfFirst { it.playerId == pid }
            if (lobbyIdx >= 0) return lobbyIdx to state.players[lobbyIdx].displayName
            return null
        }

        override fun previewBrowserPlay(
            token: String,
            placements: List<TilePlacementInput>,
            chosenLoopStarts: Map<String, Int>
        ): MatchEngine.MovePreviewResult = previewBrowserPlay(token, placements, chosenLoopStarts, emptyList())

        override fun previewBrowserPlay(
            token: String,
            placements: List<TilePlacementInput>,
            chosenLoopStarts: Map<String, Int>,
            blankExchanges: List<BlankExchange>
        ): MatchEngine.MovePreviewResult {
            val session = currentSessionProvider()
                ?: return MatchEngine.MovePreviewResult.Invalid("No active Free-for-All match")
            val lex = activeLexiconProvider()
                ?: return MatchEngine.MovePreviewResult.Invalid("Dictionary not loaded")
            val seat = resolveSeatForToken(token)?.first
                ?: return MatchEngine.MovePreviewResult.Invalid("Not joined to this match")
            return FreeForAllEngine.previewPlayForSeat(
                session = session,
                seatIndex = seat,
                placements = placements,
                lexicon = lex,
                blankExchanges = blankExchanges,
                maskMysteryBonuses = true
            )
        }

        override fun submitBrowserPlay(
            token: String,
            placements: List<TilePlacementInput>,
            chosenLoopStarts: Map<String, Int>
        ): WebActionResult = submitBrowserPlay(token, placements, chosenLoopStarts, emptyList())

        override fun submitBrowserPlay(
            token: String,
            placements: List<TilePlacementInput>,
            chosenLoopStarts: Map<String, Int>,
            blankExchanges: List<BlankExchange>
        ): WebActionResult {
            val seat = resolveSeatForToken(token)?.first
                ?: return WebActionResult(false, error = "Session not found")
            return onBrowserPlay(seat, placements, blankExchanges)
        }

        override fun submitBrowserSwap(token: String, tileIds: List<Int>): WebActionResult {
            val seat = resolveSeatForToken(token)?.first
                ?: return WebActionResult(false, error = "Session not found")
            return onBrowserSwap(seat, tileIds)
        }

        override fun submitBrowserPass(token: String): WebActionResult =
            WebActionResult(false, error = "Free-for-All has no turns — play a word or swap tiles anytime!")

        override fun submitBrowserOverride(token: String, word: String, isBan: Boolean): WebActionResult =
            WebActionResult(false, error = "Word overrides are not enabled in Free-for-All.")

        override fun inspectPlayedTile(coord: Coord): PlayedTileInspection? {
            val session = currentSessionProvider() ?: return null
            return TileInspector.inspectPlayedTile(FreeForAllEngine.asSyntheticMatchState(session, 0), coord)
        }
    }

    private fun generateFourDigitPin(): String = "%04d".format(pinRng.nextInt(10_000))

    private fun resolveLocalIpv4Address(): String? =
        LocalWebHostServer.resolvePreferredLanBindAddress()?.hostAddress
}
