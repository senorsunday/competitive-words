package com.competitivewords.app.ui

import android.app.Application
import com.competitivewords.app.R
import com.competitivewords.app.firebase.GrowingBoardSessionCodec
import com.competitivewords.app.network.LanSocketTransport
import com.competitivewords.app.network.LocalWebHostServer
import com.competitivewords.app.network.NearbyConnectionsTransport
import com.competitivewords.app.network.UsbDirectTransport
import com.competitivewords.app.network.WebActionResult
import com.competitivewords.app.network.WebHostBridge
import com.competitivewords.app.network.WebJoinResult
import com.competitivewords.app.network.WebLobbySnapshot
import com.competitivewords.core.ai.AiCommentaryMessage
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.PlayedTileInspection
import com.competitivewords.core.engine.TileInspector
import com.competitivewords.core.model.*
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.PeerTransport
import com.competitivewords.core.protocol.SameRoomGame
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates all four real-time **Same-Room Multiplayer** transports for **Growing Board Hard Mode**
 * (matching Free-for-All's real-time Same-Room options):
 * 1. **Same Wi-Fi (LAN)** — NSD auto-discovery + direct `IP:Port` encrypted TCP sockets
 * 2. **Browser Join (Web Host)** — embedded local Wi-Fi HTTP server with QR code & optional Join PIN
 * 3. **Nearby Offline (BT / Wi-Fi Direct)** — Google Nearby Connections with zero router/internet
 * 4. **USB Direct (Cable)** — USB-C tethered TCP / USB Accessory link
 *
 * The host holds the authoritative [GrowingBoardSession] (driving the real-time Hard Mode decay
 * timer and validating plays/swaps from P2P peers and web browsers) and broadcasts live updates.
 */
internal class GrowingHardSameRoomCoordinator(
    private val application: Application,
    private val localPeerIdProvider: () -> String,
    private val localPrivateKeyProvider: () -> String?,
    private val displayNameProvider: () -> String,
    private val activeRulesetProvider: () -> Ruleset,
    private val activeLangCodeProvider: () -> String,
    private val boardThemeNameProvider: () -> String,
    private val tileThemeNameProvider: () -> String,
    private val installedLexiconsProvider: () -> List<LexiconRef>,
    private val currentSessionProvider: () -> GrowingBoardSession?,
    private val previewProvider: (GrowingBoardSession, Int, List<TilePlacementInput>, List<BlankExchange>) -> MatchEngine.MovePreviewResult,
    private val stopClassicWebHost: () -> Unit,
    private val onStateChanged: (FfaSameRoomState) -> Unit,
    private val onIncomingSession: (GrowingBoardSession) -> Unit,
    private val onHostActionRequest: (fromPeerId: String, req: PeerMessage.FfaActionRequest) -> Unit,
    private val onGuestActionResponse: (PeerMessage.FfaActionResponse) -> Unit,
    private val onBrowserPlay: (seatIndex: Int, placements: List<TilePlacementInput>, blankExchanges: List<BlankExchange>) -> WebActionResult,
    private val onBrowserSwap: (seatIndex: Int, tileIds: List<Int>) -> WebActionResult
) {
    private val stateLock = Any()
    private val pinRng = SecureRandom()
    private val webHostLifecycle = WebHostLifecycleCoordinator(application)
    private val webTokenToPlayerId = ConcurrentHashMap<String, String>()

    // Peers whose hello on their current connection announced CAP_CHASE. A Chase session goes only to
    // these, so an older build that reconnects under a seated player's id gets nothing before its hello
    // is checked. Cleared when a connection opens and when the peer has no connection left.
    // Every change to it holds [chaseCapabilityLock], so a disconnect's "no connection left" check and its
    // removal can't straddle a replacement connection's hello.
    private val chaseCapablePeers: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val chaseCapabilityLock = Any()

    /** True when [peerId] holds a seat in [session] and, in a Chase room, has announced Chase support. */
    private fun mayReceiveSession(peerId: String, session: GrowingBoardSession): Boolean =
        session.seats.any { it.playerId == peerId } &&
            (resolvedDecayStyle() != GrowingBoardEngine.DecayStyle.CHASE || peerId in chaseCapablePeers)

    @Volatile private var state: FfaSameRoomState = FfaSameRoomState(growingBoard = true, boardSizeOverride = 0)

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

    /** Encodes [GrowingBoardMode] (bit 0: 1=Co-op) and [GrowingBoardEngine.DecayStyle] (bit 1: 2=Chase) into [FfaSameRoomState.boardSizeOverride]. */
    fun resolvedMode(): GrowingBoardMode =
        if (((state.boardSizeOverride ?: 0) and 1) == 1) GrowingBoardMode.COOPERATIVE else GrowingBoardMode.COMPETITIVE

    fun resolvedDecayStyle(): GrowingBoardEngine.DecayStyle =
        if (((state.boardSizeOverride ?: 0) and 2) == 2) GrowingBoardEngine.DecayStyle.CHASE else GrowingBoardEngine.DecayStyle.OUTER_RING

    private fun modeCode(mode: GrowingBoardMode, decayStyle: GrowingBoardEngine.DecayStyle = GrowingBoardEngine.DecayStyle.OUTER_RING): Int =
        (if (mode == GrowingBoardMode.COOPERATIVE) 1 else 0) or
            (if (decayStyle == GrowingBoardEngine.DecayStyle.CHASE) 2 else 0)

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
        updateState { it.copy(transport = transport, errorMessage = null, statusMessage = null) }
    }

    fun setWebHostRequirePin(requirePin: Boolean) {
        updateState { prev ->
            val nextPin = if (requirePin) prev.webHostJoinPin.ifBlank { generateFourDigitPin() } else ""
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

    fun startLanHost(
        maxPlayers: Int,
        mode: GrowingBoardMode,
        decayStyle: GrowingBoardEngine.DecayStyle = GrowingBoardEngine.DecayStyle.OUTER_RING
    ) {
        stopAll(preserveTransport = true)
        val localId = localPeerIdProvider()
        val hostName = displayNameProvider().ifBlank { "Host" }
        val roomId = "gbh-lan-${UUID.randomUUID().toString().take(8)}"
        val transport = LanSocketTransport(
            context = application,
            localPeerId = localId,
            displayName = "GBHard-$hostName",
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
                growingBoard = true,
                boardSizeOverride = modeCode(mode, decayStyle),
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
                    it.copy(hostAddressDisplay = "$ip:$port", statusMessage = "$ip:$port", errorMessage = null)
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
                    val merged = (prev.discoveredLanRooms + entry).distinctBy { "${it.host}:${it.port}" }
                    prev.copy(discoveredLanRooms = merged)
                }
            },
            onError = { err -> updateState { it.copy(isDiscovering = false, errorMessage = err) } }
        )
    }

    fun connectToLanHost(host: String, port: Int) {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty() || port !in 1..65535 || !LocalWebHostServer.isStrictLocalIpOrLoopback(cleanHost)) {
            updateState { it.copy(errorMessage = "Enter a valid local IP and port (e.g. 192.168.1.12:41234).") }
            return
        }
        val existing = lanTransport ?: LanSocketTransport(
            context = application,
            localPeerId = localPeerIdProvider(),
            displayName = displayNameProvider().ifBlank { "Player" },
            localPrivateKeyHex = localPrivateKeyProvider()
        ).also {
            lanTransport = it
            activePeerTransport = it
            attachPeerCallbacks(it, isHost = false)
        }
        updateState {
            it.copy(
                transport = FfaSameRoomTransport.LAN_WIFI,
                hostAddressDisplay = "$cleanHost:$port",
                isDiscovering = false,
                errorMessage = null
            )
        }
        existing.connectToHost(cleanHost, port) { err ->
            updateState { it.copy(errorMessage = err) }
        }
    }

    // ---- Local Web Host ----

    fun startLocalWebHost(
        maxPlayers: Int,
        mode: GrowingBoardMode,
        decayStyle: GrowingBoardEngine.DecayStyle = GrowingBoardEngine.DecayStyle.OUTER_RING
    ) {
        stopAll(preserveTransport = true)
        stopClassicWebHost()
        val localId = localPeerIdProvider()
        val hostName = displayNameProvider().ifBlank { "Host" }
        val roomId = "gbh-web-${UUID.randomUUID().toString().take(8)}"
        val requirePin = state.webHostRequirePin
        val pin = if (requirePin) state.webHostJoinPin.ifBlank { generateFourDigitPin() } else ""

        updateState {
            it.copy(
                transport = FfaSameRoomTransport.LOCAL_WEB_HOST,
                isActive = true,
                isHost = true,
                roomId = roomId,
                hostPeerId = localId,
                webHostRequirePin = requirePin,
                webHostJoinPin = pin,
                growingBoard = true,
                boardSizeOverride = modeCode(mode, decayStyle),
                maxPlayers = maxPlayers.coerceIn(2, 4),
                players = listOf(FfaSameRoomPlayer(localId, hostName, isHost = true)),
                errorMessage = null
            )
        }

        webHostLifecycle.start(
            bridge = createGrowingHardWebHostBridge(),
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
                updateState {
                    it.copy(
                        isActive = false,
                        isHost = false,
                        webHostUrls = emptyList(),
                        errorMessage = err
                    )
                }
            }
        )
    }

    // ---- Nearby Offline ----

    fun startNearbyHost(
        maxPlayers: Int,
        mode: GrowingBoardMode,
        decayStyle: GrowingBoardEngine.DecayStyle = GrowingBoardEngine.DecayStyle.OUTER_RING
    ) {
        stopAll(preserveTransport = true)
        val localId = localPeerIdProvider()
        val hostName = displayNameProvider().ifBlank { "Host" }
        val roomId = "gbh-nb-${UUID.randomUUID().toString().take(8)}"
        val transport = NearbyConnectionsTransport(
            context = application,
            localPeerId = localId,
            displayName = "GBHard-$hostName",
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
                growingBoard = true,
                boardSizeOverride = modeCode(mode, decayStyle),
                maxPlayers = maxPlayers.coerceIn(2, 4),
                players = listOf(FfaSameRoomPlayer(localId, hostName, isHost = true)),
                discoveredNearbyEndpoints = emptyList(),
                isDiscovering = false,
                errorMessage = null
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
                errorMessage = null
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
            onError = { err -> updateState { it.copy(isDiscovering = false, errorMessage = err) } }
        )
    }

    fun joinNearbyEndpoint(endpointId: String) {
        val transport = nearbyTransport ?: return
        transport.requestConnection(endpointId) { err ->
            updateState { it.copy(errorMessage = err) }
        }
    }

    // ---- Direct USB Cable ----

    fun startUsbHost(
        maxPlayers: Int,
        mode: GrowingBoardMode,
        decayStyle: GrowingBoardEngine.DecayStyle = GrowingBoardEngine.DecayStyle.OUTER_RING
    ) {
        stopAll(preserveTransport = true)
        val localId = localPeerIdProvider()
        val hostName = displayNameProvider().ifBlank { "Host" }
        val roomId = "gbh-usb-${UUID.randomUUID().toString().take(8)}"
        val transport = UsbDirectTransport(
            context = application,
            localPeerId = localId,
            displayName = "GBHard-$hostName",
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
                growingBoard = true,
                boardSizeOverride = modeCode(mode, decayStyle),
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

    fun broadcastSession(session: GrowingBoardSession) {
        val current = state
        if (!current.isActive || !current.isHost) return
        if (current.transport == FfaSameRoomTransport.LOCAL_WEB_HOST) {
            webHostLifecycle.bumpStateVersion()
        } else {
            val transport = activePeerTransport ?: return
            // Only seated players get the session (it holds every rack); a connected peer that was
            // refused, such as a pre-Chase build in a Chase room, never receives match data.
            for (peerId in transport.connectedPeerIds()) {
                if (mayReceiveSession(peerId, session)) sendSnapshotToPeer(peerId, session)
            }
        }
    }

    fun sendSnapshotToPeer(peerId: String, session: GrowingBoardSession) {
        val transport = activePeerTransport ?: return
        val json = GrowingBoardSessionCodec.encode(session)
        transport.sendToPeer(
            peerId,
            PeerMessage.FfaSnapshotSync(
                sessionId = session.sessionId,
                boardVersion = GrowingBoardSessionCodec.syncRevision(session),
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
        synchronized(chaseCapabilityLock) { chaseCapablePeers.clear() }

        val keptTransport = if (preserveTransport) state.transport else FfaSameRoomTransport.LAN_WIFI
        val keptPinReq = state.webHostRequirePin
        val keptPin = state.webHostJoinPin
        updateState {
            FfaSameRoomState(
                transport = keptTransport,
                growingBoard = true,
                boardSizeOverride = 0,
                webHostRequirePin = keptPinReq,
                webHostJoinPin = keptPin
            )
        }
    }

    // ---- Internal Peer Callbacks ----

    private fun attachPeerCallbacks(transport: PeerTransport, isHost: Boolean) {
        transport.setConnectionListener { peerId, connected ->
            if (connected) {
                // A new connection proves nothing until its own hello announces CAP_CHASE.
                synchronized(chaseCapabilityLock) { chaseCapablePeers.remove(peerId) }
                transport.sendToPeer(
                    peerId,
                    PeerMessage.LobbyHello(
                        peerId = localPeerIdProvider(),
                        displayName = displayNameProvider().ifBlank { "Player" },
                        lexiconChecksums = emptyMap(),
                        gameKind = SameRoomGame.GROWING_HARD,
                        capabilities = setOf(SameRoomGame.CAP_CHASE)
                    )
                )
                if (isHost) {
                    val existingSession = currentSessionProvider()
                    if (existingSession != null && existingSession.seats.any { it.playerId == peerId }) {
                        // In a Chase room the snapshot waits for this connection's hello, which proves
                        // the build plays Chase; the hello handler sends it.
                        if (mayReceiveSession(peerId, existingSession)) sendSnapshotToPeer(peerId, existingSession)
                    } else {
                        broadcastLobbySync()
                    }
                }
            } else {
                // Transports drop the old session before this callback, so a replacement connection
                // may already be registered and have announced Chase. Leave its record alone.
                // A replacement registers with the transport before its hello, and its hello's update takes
                // the same lock, so it either shows up in this check or lands after the removal.
                synchronized(chaseCapabilityLock) {
                    if (peerId !in transport.connectedPeerIds()) chaseCapablePeers.remove(peerId)
                }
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
                        if (message.gameKind != SameRoomGame.GROWING_HARD) return@setMessageListener
                        synchronized(chaseCapabilityLock) {
                            if (SameRoomGame.CAP_CHASE in message.capabilities) {
                                chaseCapablePeers.add(senderId)
                            } else {
                                chaseCapablePeers.remove(senderId)
                            }
                        }
                        // Builds from before Chase don't announce CAP_CHASE and would play a Chase room
                        // under Outer-Ring rules. Don't seat them; the lobby they receive has a game
                        // kind they don't know, so they leave it.
                        if (resolvedDecayStyle() == GrowingBoardEngine.DecayStyle.CHASE &&
                            SameRoomGame.CAP_CHASE !in message.capabilities
                        ) {
                            broadcastLobbySync()
                            return@setMessageListener
                        }
                        val cleanName = Ruleset.sanitizeName(message.displayName).take(24).ifBlank { "Player" }
                        val activeMatch = currentSessionProvider()
                        if (activeMatch != null) {
                            if (mayReceiveSession(senderId, activeMatch)) {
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
                        if (!SameRoomGame.isGrowingHard(message.gameKind)) {
                            // A lobby for the other game: leave before joining its roster.
                            stopAll(preserveTransport = true)
                            updateState { it.copy(errorMessage = "That room is hosting Free-for-All.") }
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
                                growingBoard = true,
                                boardSizeOverride = message.boardSizeOverride ?: 0,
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
                        if (message.snapshotJson.length > 400_000) return@setMessageListener
                        if (!GrowingBoardSessionCodec.isGrowingBoardSnapshot(message.snapshotJson)) return@setMessageListener
                        val decoded = GrowingBoardSessionCodec.decode(
                            message.snapshotJson,
                            installedLexiconsProvider()
                        ) ?: return@setMessageListener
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

    /** Chase lobbies use their own game kind, which builds from before Chase refuse (see [SameRoomGame]). */
    private fun lobbyGameKind(): String =
        if (resolvedDecayStyle() == GrowingBoardEngine.DecayStyle.CHASE) SameRoomGame.GROWING_HARD_CHASE
        else SameRoomGame.GROWING_HARD

    private fun broadcastLobbySync() {
        val current = state
        val transport = activePeerTransport ?: return
        if (!current.isActive || !current.isHost) return
        transport.broadcast(
            PeerMessage.FfaLobbySync(
                roomId = current.roomId,
                hostPeerId = current.hostPeerId,
                hostName = current.players.firstOrNull()?.displayName ?: displayNameProvider(),
                growingBoard = true,
                boardSizeOverride = current.boardSizeOverride,
                maxPlayers = current.maxPlayers,
                players = current.players.map { it.playerId to it.displayName },
                started = currentSessionProvider() != null,
                gameKind = lobbyGameKind()
            )
        )
    }

    // ---- Embedded Local Web Host Bridge for Growing Board Hard Mode ----

    private fun createGrowingHardWebHostBridge(): WebHostBridge = object : WebHostBridge {
        override fun currentStateVersion(): Long = webHostLifecycle.currentVersion

        override fun currentLobbySnapshot(): WebLobbySnapshot {
            val s = state
            val base = activeRulesetProvider()
            val modeLabel = if (resolvedMode() == GrowingBoardMode.COOPERATIVE) "Co-op" else "Competitive"
            val isChase = resolvedDecayStyle() == GrowingBoardEngine.DecayStyle.CHASE
            val seats = s.players.mapIndexed { idx, p ->
                PlayerSeat(idx, p.playerId, p.displayName, PlayerKind.HUMAN)
            }
            return WebLobbySnapshot(
                hostDisplayName = s.players.firstOrNull()?.displayName ?: displayNameProvider(),
                rulesetName = if (isChase) "Growing Board Chase · $modeLabel" else "Growing Board Hard · $modeLabel",
                boardWidth = GrowingBoardEngine.INITIAL_BOARD_SIZE,
                boardHeight = GrowingBoardEngine.INITIAL_BOARD_SIZE,
                topologyLabel = if (isChase) "Growing Board (Chase Center Decay)" else "Growing Board (Hard Decay)",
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
            return projectGrowingBoardSessionToMatchState(session)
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
                        it.playerId.startsWith("gbh-web-") && it.displayName.equals(cleanName, ignoreCase = true)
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
                    return WebJoinResult(false, error = "A Growing Board Hard Mode match is already in progress.")
                }

                val current = state
                if (admissionClosed) {
                    return WebJoinResult(false, error = "The match is starting. Join the next one.")
                }
                if (current.players.size >= current.maxPlayers) {
                    return WebJoinResult(false, error = "Room is full (${current.players.size}/${current.maxPlayers}).")
                }
                val newToken = UUID.randomUUID().toString()
                val pid = "gbh-web-${newToken.take(8)}"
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
                ?: return MatchEngine.MovePreviewResult.Invalid("No active Growing Board match")
            val seat = resolveSeatForToken(token)?.first
                ?: return MatchEngine.MovePreviewResult.Invalid("Not joined to this match")
            return previewProvider(session, seat, placements, blankExchanges)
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
            WebActionResult(false, error = "In Growing Board, play a word or swap tiles.")

        override fun submitBrowserOverride(token: String, word: String, isBan: Boolean): WebActionResult =
            WebActionResult(false, error = "Word overrides are not enabled in Growing Board.")

        override fun inspectPlayedTile(coord: Coord): PlayedTileInspection? {
            val session = currentSessionProvider() ?: return null
            return TileInspector.inspectPlayedTile(projectGrowingBoardSessionToMatchState(session), coord)
        }
    }

    private fun generateFourDigitPin(): String = "%04d".format(pinRng.nextInt(10_000))

    private fun resolveLocalIpv4Address(): String? =
        LocalWebHostServer.resolvePreferredLanBindAddress()?.hostAddress
}

/** Projects a [GrowingBoardSession] into a [MatchState] for Local Web Host browser clients. */
internal fun projectGrowingBoardSessionToMatchState(session: GrowingBoardSession): MatchState {
    val slot = session.sharedSlot()
    val maskedBoard = GrowingBoardEngine.boardMaskedForSeat(session, session.activeSeatIndex)
    val decaySuffix = if (session.hardModeDecay) {
        " · ⏱ ${session.decaySecondsForSeat(session.activeSeatIndex)}s"
    } else {
        ""
    }
    val modeLabel = when (session.mode) {
        GrowingBoardMode.COOPERATIVE -> "Growing Co-op"
        GrowingBoardMode.COMPETITIVE -> "Growing Board"
        GrowingBoardMode.SOLO -> "Growing Solo"
    }
    val hardLabel = if (session.hardModeDecay) " Hard" else ""
    val endReasonText = if (session.isFinished) {
        if (session.lastDecayEvent?.collapsed == true) "Board collapsed from decay" else "No legal moves remaining"
    } else null
    return MatchState(
        matchId = session.sessionId,
        ruleset = session.ruleset.copy(
            name = "$modeLabel$hardLabel (${slot.activePlayableSize.coerceAtLeast(1)}×${slot.activePlayableSize.coerceAtLeast(1)})$decaySuffix",
            boardWidth = maskedBoard.width,
            boardHeight = maskedBoard.height
        ),
        seats = session.seats,
        board = maskedBoard,
        racks = session.racks,
        rackCounts = session.seats.associate { it.seatIndex to (session.racks[it.seatIndex]?.size ?: 0) },
        scores = session.scores,
        remainingBagCount = slot.tileBag.size,
        activeSeatIndex = session.activeSeatIndex,
        turnNumber = session.turnNumber,
        consecutiveScorelessTurns = slot.consecutiveSwaps,
        status = if (session.isFinished) MatchStatus.FINISHED else MatchStatus.IN_PROGRESS,
        turnHistory = slot.turnHistory,
        activeOverrides = session.ruleset.wordOverrides,
        endReason = endReasonText
    )
}
