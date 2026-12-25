package com.competitivewords.app.network

import com.competitivewords.core.model.*
import com.competitivewords.core.protocol.PeerMessage
import com.competitivewords.core.protocol.SameRoomGame
import org.json.JSONArray
import org.json.JSONObject

/**
 * Dependency-free JSON wire codec (using Android's built-in org.json) for transmitting
 * PeerMessage envelopes across Nearby Connections, LAN TCP sockets, and RemoteRelayTransport.
 */
object WireCodec {

    /** Largest frame any transport may hand to [decode]; sized for a reliable-wrapped 10,000-tile shuffle. */
    internal const val MAX_WIRE_BYTES = 4608 * 1024 - 4096 // leaves room for relay encryption overhead
    internal const val MAX_SEATS = 8
    internal const val MAX_DECK_SLOTS = 10_000
    internal const val MAX_PLACEMENTS_PER_TURN = 64
    internal const val MAX_WORD_OVERRIDES = 2_000
    internal const val MAX_CUSTOM_BONUSES = 10_000
    internal const val MAX_CUSTOM_TILES = 512
    internal const val MAX_LEX_REFS = 32
    internal const val MAX_CAPABILITIES = 16
    internal const val MAX_MAP_ENTRIES = 10_000

    fun encode(msg: PeerMessage): ByteArray {
        val root = JSONObject()
        when (msg) {
            is PeerMessage.LobbyHello -> {
                root.put("t", "hello")
                root.put("peerId", msg.peerId)
                root.put("name", msg.displayName)
                root.put("checksums", JSONObject(msg.lexiconChecksums))
                msg.gameKind?.let { root.put("game", it) }
                if (msg.capabilities.isNotEmpty()) root.put("caps", JSONArray(msg.capabilities.sorted()))
            }
            is PeerMessage.RulesetSync -> {
                root.put("t", "ruleset")
                root.put("matchId", msg.matchId)
                root.put("ruleset", encodeRuleset(msg.ruleset))
                root.put("seats", JSONArray().apply { msg.seats.forEach { put(encodeSeat(it)) } })
                if (msg.liveRules) root.put("liveRules", true)
            }
            is PeerMessage.ShuffleDeckStep -> {
                root.put("t", "mp_shuffle")
                root.put("matchId", msg.matchId)
                root.put("step", msg.stepIndex)
                root.put("deck", JSONArray(msg.encryptedDeckHex))
                msg.proof?.let { root.put("pf", it) }
            }
            is PeerMessage.LockSlotsStep -> {
                root.put("t", "mp_lock")
                root.put("matchId", msg.matchId)
                root.put("step", msg.stepIndex)
                root.put("slots", JSONArray(msg.slotIds))
                root.put("deck", JSONArray(msg.lockedDeckHex))
                msg.proof?.let { root.put("pf", it) }
            }
            is PeerMessage.DrawKeyShares -> {
                root.put("t", "mp_draw")
                root.put("matchId", msg.matchId)
                root.put("seat", msg.targetSeatIndex)
                root.put("keys", JSONObject().apply { msg.slotKeysHex.forEach { (k, v) -> put(k.toString(), v) } })
            }
            is PeerMessage.SwapRemaskStep -> {
                root.put("t", "mp_swap_rm")
                root.put("matchId", msg.matchId)
                root.put("seat", msg.swapperSeatIndex)
                root.put("ret", JSONArray(msg.returnedSlotIds))
                root.put("pool", JSONArray(msg.poolSlotIds))
                root.put("step", msg.stepIndex)
                root.put("deck", JSONArray(msg.remaskedHex))
                msg.proof?.let { root.put("pf", it) }
            }
            is PeerMessage.SwapShuffleStep -> {
                root.put("t", "mp_swap_sh")
                root.put("matchId", msg.matchId)
                root.put("seat", msg.swapperSeatIndex)
                root.put("pool", JSONArray(msg.poolSlotIds))
                root.put("step", msg.stepIndex)
                root.put("deck", JSONArray(msg.shuffledHex))
                msg.proof?.let { root.put("pf", it) }
            }
            is PeerMessage.SwapLockStep -> {
                root.put("t", "mp_swap_lk")
                root.put("matchId", msg.matchId)
                root.put("seat", msg.swapperSeatIndex)
                root.put("slots", JSONArray(msg.newSlotIds))
                root.put("step", msg.stepIndex)
                root.put("deck", JSONArray(msg.lockedHex))
                msg.proof?.let { root.put("pf", it) }
            }
            is PeerMessage.SignedTurnBroadcast -> {
                root.put("t", "turn")
                root.put("matchId", msg.matchId)
                root.put("record", encodeTurnRecord(msg.record))
                root.put("revealKeys", JSONObject().apply { msg.playedSlotRevealKeysHex.forEach { (k, v) -> put(k.toString(), v) } })
                root.put("tileSlots", JSONObject().apply { msg.playedTileSlots.forEach { (k, v) -> put(k.toString(), v) } })
                root.put("drawn", msg.drawnCount)
                if (msg.challengesResolved > 0) root.put("chal", msg.challengesResolved)
            }
            is PeerMessage.ChallengeBroadcast -> {
                root.put("t", "challenge")
                root.put("matchId", msg.matchId)
                root.put("seat", msg.challengerSeatIndex)
                root.put("turn", msg.turnNumber)
                root.put("ts", msg.timestampEpochMs)
                root.put("sig", msg.signatureHex)
            }
            is PeerMessage.ResignKeyRelease -> {
                root.put("t", "resign")
                root.put("matchId", msg.matchId)
                root.put("seat", msg.seatIndex)
                root.put("record", encodeTurnRecord(msg.record))
                root.put("keys", JSONObject().apply { msg.releasedUndrawnKeysHex.forEach { (k, v) -> put(k.toString(), v) } })
            }
            is PeerMessage.WordOverrideProposed -> {
                root.put("t", "ov_prop")
                root.put("matchId", msg.matchId)
                root.put("id", msg.proposalId)
                root.put("word", msg.word)
                root.put("isBan", msg.isBan)
                root.put("by", msg.proposedByPlayerId)
            }
            is PeerMessage.WordOverrideVoted -> {
                root.put("t", "ov_vote")
                root.put("matchId", msg.matchId)
                root.put("id", msg.proposalId)
                root.put("voter", msg.voterPlayerId)
                root.put("approve", msg.approve)
            }
            is PeerMessage.EndGameRackReveal -> {
                root.put("t", "end_reveal")
                root.put("matchId", msg.matchId)
                root.put("seat", msg.seatIndex)
                root.put("keys", JSONObject().apply { msg.rackSlotRevealKeysHex.forEach { (k, v) -> put(k.toString(), v) } })
                root.put("slots", JSONObject().apply { msg.rackTileSlots.forEach { (k, v) -> put(k.toString(), v) } })
            }
            is PeerMessage.SeatScopeChangeProposed -> {
                root.put("t", "seat_prop")
                root.put("matchId", msg.matchId)
                root.put("id", msg.proposalId)
                root.put("targetSeat", msg.targetSeatIndex)
                root.put("scope", msg.newScope.name)
                root.put("proposer", msg.proposerSeatIndex)
            }
            is PeerMessage.SeatScopeChangeVoted -> {
                root.put("t", "seat_vote")
                root.put("matchId", msg.matchId)
                root.put("id", msg.proposalId)
                root.put("voterSeat", msg.voterSeatIndex)
                root.put("approve", msg.approve)
            }
            is PeerMessage.ReliableEnvelope -> {
                root.put("t", "rel")
                root.put("seq", msg.seqId)
                root.put("crc", msg.crc32Hex)
                root.put("p", msg.payloadBase64)
                if (msg.session.isNotEmpty()) root.put("ss", msg.session)
            }
            is PeerMessage.AckFrame -> {
                root.put("t", "ack")
                root.put("seq", msg.seqId)
                root.put("ok", msg.ok)
                if (msg.session.isNotEmpty()) root.put("ss", msg.session)
            }
            is PeerMessage.TurnStateSync -> {
                root.put("t", "turn_sync")
                root.put("matchId", msg.matchId)
                root.put("turn", msg.turnNumber)
                root.put("code", msg.encodedTurnCode)
            }
            is PeerMessage.FfaLobbySync -> {
                root.put("t", "ffa_lobby")
                root.put("roomId", msg.roomId)
                root.put("hostId", msg.hostPeerId)
                root.put("hostName", msg.hostName)
                root.put("growing", msg.growingBoard)
                if (msg.boardSizeOverride != null) root.put("bSize", msg.boardSizeOverride)
                root.put("maxP", msg.maxPlayers)
                root.put("started", msg.started)
                root.put("game", msg.gameKind)
                root.put("players", JSONArray().apply {
                    msg.players.forEach { (pid, name) ->
                        put(JSONObject().put("id", pid).put("n", name))
                    }
                })
            }
            is PeerMessage.FfaSnapshotSync -> {
                root.put("t", "ffa_snap")
                root.put("sid", msg.sessionId)
                root.put("ver", msg.boardVersion)
                root.put("json", msg.snapshotJson)
            }
            is PeerMessage.FfaActionRequest -> {
                root.put("t", "ffa_req")
                root.put("sid", msg.sessionId)
                root.put("rid", msg.requestId)
                root.put("bw", msg.expectedBoardWidth)
                root.put("kind", msg.actionKind)
                if (msg.placements.isNotEmpty()) {
                    root.put("pl", JSONArray().apply {
                        msg.placements.forEach { p ->
                            put(JSONObject().apply {
                                put("x", p.coord.x); put("y", p.coord.y); put("tid", p.tileId)
                                if (p.assignedBlankSymbol != null) put("blk", p.assignedBlankSymbol)
                            })
                        }
                    })
                }
                if (msg.blankExchanges.isNotEmpty()) {
                    root.put("bx", JSONArray().apply {
                        msg.blankExchanges.forEach { bx ->
                            put(JSONObject().apply {
                                put("x", bx.boardCoord.x); put("y", bx.boardCoord.y); put("tid", bx.rackTileId)
                            })
                        }
                    })
                }
                if (msg.swapTileIds.isNotEmpty()) {
                    root.put("sw", JSONArray(msg.swapTileIds))
                }
            }
            is PeerMessage.FfaActionResponse -> {
                root.put("t", "ffa_res")
                root.put("sid", msg.sessionId)
                root.put("rid", msg.requestId)
                root.put("ok", msg.accepted)
                if (msg.collision) root.put("col", true)
                msg.errorMessage?.let { root.put("err", it) }
                root.put("ver", msg.boardVersion)
            }
        }
        return root.toString().toByteArray(Charsets.UTF_8)
    }

    fun decode(bytes: ByteArray): PeerMessage {
        require(bytes.size <= MAX_WIRE_BYTES) { "Wire message exceeds safe size limit" }
        val root = JSONObject(bytes.toString(Charsets.UTF_8))
        return when (val type = root.getString("t")) {
            "hello" -> PeerMessage.LobbyHello(
                peerId = root.getString("peerId").take(128),
                displayName = Ruleset.sanitizeName(root.getString("name")).take(64).ifBlank { "Player" },
                lexiconChecksums = decodeStringMap(root.getJSONObject("checksums"), maxEntries = MAX_LEX_REFS),
                gameKind = root.optString("game", "").take(32).ifBlank { null },
                capabilities = root.optJSONArray("caps")?.let { arr ->
                    (0 until minOf(arr.length(), MAX_CAPABILITIES)).mapNotNull { i ->
                        arr.optString(i, "").take(32).ifBlank { null }
                    }.toSet()
                } ?: emptySet()
            )
            "ruleset" -> PeerMessage.RulesetSync(
                matchId = root.getString("matchId"),
                ruleset = decodeRuleset(root.getJSONObject("ruleset")),
                seats = decodeSeatList(root.getJSONArray("seats")),
                liveRules = root.optBoolean("liveRules", false)
            )
            "mp_shuffle" -> PeerMessage.ShuffleDeckStep(
                matchId = root.getString("matchId"),
                stepIndex = root.getInt("step"),
                encryptedDeckHex = decodeStringList(root.getJSONArray("deck")),
                proof = optProof(root)
            )
            "mp_lock" -> PeerMessage.LockSlotsStep(
                matchId = root.getString("matchId"),
                stepIndex = root.getInt("step"),
                slotIds = decodeIntList(root.getJSONArray("slots")),
                lockedDeckHex = decodeStringList(root.getJSONArray("deck")),
                proof = optProof(root)
            )
            "mp_draw" -> PeerMessage.DrawKeyShares(
                matchId = root.getString("matchId"),
                targetSeatIndex = root.getInt("seat"),
                slotKeysHex = decodeIntStringMap(root.getJSONObject("keys"))
            )
            "mp_swap_rm" -> PeerMessage.SwapRemaskStep(
                matchId = root.getString("matchId"),
                swapperSeatIndex = root.getInt("seat"),
                returnedSlotIds = decodeIntList(root.getJSONArray("ret")),
                poolSlotIds = decodeIntList(root.getJSONArray("pool")),
                stepIndex = root.getInt("step"),
                remaskedHex = decodeStringList(root.getJSONArray("deck")),
                proof = optProof(root)
            )
            "mp_swap_sh" -> PeerMessage.SwapShuffleStep(
                matchId = root.getString("matchId"),
                swapperSeatIndex = root.getInt("seat"),
                poolSlotIds = decodeIntList(root.getJSONArray("pool")),
                stepIndex = root.getInt("step"),
                shuffledHex = decodeStringList(root.getJSONArray("deck")),
                proof = optProof(root)
            )
            "mp_swap_lk" -> PeerMessage.SwapLockStep(
                matchId = root.getString("matchId"),
                swapperSeatIndex = root.getInt("seat"),
                newSlotIds = decodeIntList(root.getJSONArray("slots")),
                stepIndex = root.getInt("step"),
                lockedHex = decodeStringList(root.getJSONArray("deck")),
                proof = optProof(root)
            )
            "turn" -> PeerMessage.SignedTurnBroadcast(
                matchId = root.getString("matchId"),
                record = decodeTurnRecord(root.getJSONObject("record")),
                playedSlotRevealKeysHex = decodeIntStringMap(root.getJSONObject("revealKeys")),
                playedTileSlots = decodeIntIntMap(root.getJSONObject("tileSlots")),
                drawnCount = root.getInt("drawn"),
                challengesResolved = root.optInt("chal", 0)
            )
            "challenge" -> PeerMessage.ChallengeBroadcast(
                matchId = root.getString("matchId"),
                challengerSeatIndex = root.getInt("seat"),
                turnNumber = root.getInt("turn"),
                timestampEpochMs = root.getLong("ts"),
                signatureHex = root.getString("sig").take(256)
            )
            "resign" -> PeerMessage.ResignKeyRelease(
                matchId = root.getString("matchId"),
                seatIndex = root.getInt("seat"),
                record = decodeTurnRecord(root.getJSONObject("record")),
                releasedUndrawnKeysHex = decodeIntStringMap(root.getJSONObject("keys"))
            )
            "ov_prop" -> PeerMessage.WordOverrideProposed(
                matchId = root.getString("matchId"),
                proposalId = root.getString("id"),
                word = root.getString("word"),
                isBan = root.getBoolean("isBan"),
                proposedByPlayerId = root.getString("by")
            )
            "ov_vote" -> PeerMessage.WordOverrideVoted(
                matchId = root.getString("matchId"),
                proposalId = root.getString("id"),
                voterPlayerId = root.getString("voter"),
                approve = root.getBoolean("approve")
            )
            "end_reveal" -> PeerMessage.EndGameRackReveal(
                matchId = root.getString("matchId"),
                seatIndex = root.getInt("seat"),
                rackSlotRevealKeysHex = decodeIntStringMap(root.getJSONObject("keys")),
                rackTileSlots = decodeIntIntMap(root.getJSONObject("slots"))
            )
            "seat_prop" -> PeerMessage.SeatScopeChangeProposed(
                matchId = root.getString("matchId"),
                proposalId = root.getString("id"),
                targetSeatIndex = root.getInt("targetSeat"),
                newScope = runCatching { SeatControlScope.valueOf(root.getString("scope")) }
                    .getOrDefault(SeatControlScope.THIS_DEVICE),
                proposerSeatIndex = root.getInt("proposer")
            )
            "seat_vote" -> PeerMessage.SeatScopeChangeVoted(
                matchId = root.getString("matchId"),
                proposalId = root.getString("id"),
                voterSeatIndex = root.getInt("voterSeat"),
                approve = root.getBoolean("approve")
            )
            "rel" -> PeerMessage.ReliableEnvelope(
                seqId = root.getLong("seq"),
                crc32Hex = root.getString("crc"),
                payloadBase64 = root.getString("p"),
                session = root.optString("ss", "").take(64)
            )
            "ack" -> PeerMessage.AckFrame(
                seqId = root.getLong("seq"),
                ok = root.optBoolean("ok", true),
                session = root.optString("ss", "").take(64)
            )
            "turn_sync" -> PeerMessage.TurnStateSync(
                matchId = root.getString("matchId"),
                turnNumber = root.getInt("turn"),
                encodedTurnCode = root.getString("code")
            )
            "ffa_lobby" -> {
                val pArr = root.optJSONArray("players") ?: JSONArray()
                require(pArr.length() <= MAX_SEATS) { "Too many lobby players" }
                val players = (0 until pArr.length()).map { i ->
                    val po = pArr.getJSONObject(i)
                    po.getString("id").take(128) to Ruleset.sanitizeName(po.optString("n", "Player")).take(40).ifBlank { "Player" }
                }
                val gameKind = root.optString("game", SameRoomGame.FREE_FOR_ALL).take(32)
                PeerMessage.FfaLobbySync(
                    roomId = root.getString("roomId").take(64),
                    hostPeerId = root.getString("hostId").take(128),
                    hostName = Ruleset.sanitizeName(root.optString("hostName", "Host")).take(40).ifBlank { "Host" },
                    growingBoard = root.optBoolean("growing", false),
                    // Growing Board Hard lobbies reuse bSize as a bitmask mode code:
                    // bit 0 = Co-op (1), bit 1 = Chase (2), yielding 0..3. Real board sizes stay within 5..51.
                    boardSizeOverride = if (root.has("bSize")) {
                        root.getInt("bSize").let {
                            if (SameRoomGame.isGrowingHard(gameKind)) it.coerceIn(0, 3) else it.coerceIn(5, 51)
                        }
                    } else null,
                    maxPlayers = root.optInt("maxP", 4).coerceIn(2, MAX_SEATS),
                    players = players,
                    started = root.optBoolean("started", false),
                    gameKind = gameKind
                )
            }
            "ffa_snap" -> PeerMessage.FfaSnapshotSync(
                sessionId = root.getString("sid").take(64),
                boardVersion = root.getInt("ver"),
                snapshotJson = root.getString("json")
            )
            "ffa_req" -> {
                val pArr = root.optJSONArray("pl")
                val placements = if (pArr != null) {
                    require(pArr.length() <= MAX_PLACEMENTS_PER_TURN) { "Too many tile placements" }
                    (0 until pArr.length()).map { i ->
                        val po = pArr.getJSONObject(i)
                        TilePlacementInput(
                            coord = Coord(po.getInt("x"), po.getInt("y")),
                            tileId = po.getInt("tid"),
                            assignedBlankSymbol = po.optString("blk").take(8).takeIf { it.isNotEmpty() }
                        )
                    }
                } else emptyList()
                val bxArr = root.optJSONArray("bx")
                val exchanges = if (bxArr != null) {
                    require(bxArr.length() <= MAX_PLACEMENTS_PER_TURN) { "Too many blank exchanges" }
                    (0 until bxArr.length()).map { i ->
                        val bo = bxArr.getJSONObject(i)
                        BlankExchange(Coord(bo.getInt("x"), bo.getInt("y")), bo.getInt("tid"))
                    }
                } else emptyList()
                val swArr = root.optJSONArray("sw")
                val swapIds = if (swArr != null) decodeIntList(swArr, maxItems = MAX_PLACEMENTS_PER_TURN) else emptyList()
                PeerMessage.FfaActionRequest(
                    sessionId = root.getString("sid").take(64),
                    requestId = root.getString("rid").take(64),
                    expectedBoardWidth = root.optInt("bw", 11).coerceIn(4, 100),
                    actionKind = root.getString("kind").take(32),
                    placements = placements,
                    blankExchanges = exchanges,
                    swapTileIds = swapIds
                )
            }
            "ffa_res" -> PeerMessage.FfaActionResponse(
                sessionId = root.getString("sid"),
                requestId = root.getString("rid"),
                accepted = root.optBoolean("ok", false),
                collision = root.optBoolean("col", false),
                errorMessage = root.optString("err", "").takeIf { it.isNotEmpty() },
                boardVersion = root.optInt("ver", 0)
            )
            else -> error("Unknown PeerMessage wire type: $type")
        }
    }

    fun encodeRuleset(r: Ruleset): JSONObject = JSONObject().apply {
        put("id", r.id)
        put("name", r.name)
        put("w", r.boardWidth)
        put("h", r.boardHeight)
        put("wrapH", r.topology.wrapHorizontal)
        put("wrapV", r.topology.wrapVertical)
        put("bonusKind", r.bonusLayout.kind.name)
        put("geo", r.bonusLayout.geometricPattern.name)
        put("seed", r.bonusLayout.seed)
        put("dl", r.bonusLayout.density.doubleLetterRatio)
        put("tl", r.bonusLayout.density.tripleLetterRatio)
        put("dw", r.bonusLayout.density.doubleWordRatio)
        put("tw", r.bonusLayout.density.tripleWordRatio)
        if (r.bonusLayout.customOverrides.isNotEmpty()) {
            put("customBonuses", JSONArray().apply {
                r.bonusLayout.customOverrides.forEach { (coord, bonus) ->
                    put(JSONObject().put("x", coord.x).put("y", coord.y).put("b", bonus.name))
                }
            })
        }
        put("langs", JSONArray(r.languageCodes))
        put("lexRefs", JSONArray().apply {
            r.lexiconRefs.forEach { ref ->
                put(JSONObject().apply {
                    put("id", ref.id); put("lang", ref.languageCode)
                    put("name", ref.displayName); put("sha", ref.sha256); put("imp", ref.isUserImported)
                })
            }
        })
        put("splitDigraphs", r.splitDigraphsInMixedLanguage)
        put("autoScale", r.autoScaleTileBag)
        if (r.targetTileBagSize != null) put("bagTarget", r.targetTileBagSize)
        r.customTileDistribution?.specs?.filter { it.count > 0 }?.takeIf { it.isNotEmpty() }?.let { specs ->
            put("customTiles", JSONArray().apply {
                specs.forEach { spec ->
                    put(JSONObject().apply {
                        put("s", if (spec.isBlank) "" else spec.symbol)
                        put("c", spec.count)
                        put("p", if (spec.isBlank) 0 else spec.points)
                        if (spec.isBlank) put("b", true)
                    })
                }
            })
        }
        put("rackSize", r.rackSize)
        put("fullRackBonus", r.fullRackBonus)
        put("minSwap", r.minBagSizeForSwap)
        put("scorelessMult", r.scorelessTurnsMultiplier)
        put("clockMode", r.matchClock.mode.name)
        put("turnSec", r.matchClock.perTurnSeconds)
        put("chessSec", r.matchClock.chessTotalSeconds)
        put("otPolicy", r.matchClock.overtimePolicy.name)
        put("otPen", r.matchClock.overtimePenaltyPerMinute)
        put("ovId", r.wordOverrides.id)
        put("ovName", r.wordOverrides.name)
        put("added", JSONArray(r.wordOverrides.addedWords.toList()))
        put("banned", JSONArray(r.wordOverrides.bannedWords.toList()))
        put("ovLock", r.overrideLock)
        put("freePlay", r.freePlayHonorRules)
        put("challengePolicy", r.challengePolicy.name)
        put("allowReverseH", r.allowReverseHorizontal)
        put("allowReverseV", r.allowReverseVertical)
        put("doubleBidir", r.hasOppositeDirections && r.doubleBidirectionalWords)
        put("triplePalin", r.hasOppositeDirections && r.triplePalindromeWords)
        put("stealBlank", r.allowStealBlank)
        put("mysteryBonuses", r.mysteryBonusSquares)
        if (r.handicapBlankDeficit > 0) put("handicapDeficit", r.handicapBlankDeficit)
        if (r.shiftyIntervalTurns in 2..12) put("shiftyInterval", r.shiftyIntervalTurns)
        if (!r.shiftyLineShiftsEnabled) put("shiftyLineShifts", false)
        if (r.shiftyRingRotationEnabled) put("shiftyRingRot", true)
        if (r.shiftyRingCenterOnly) put("shiftyRingCenter", true)
    }

    fun decodeRuleset(o: JSONObject): Ruleset {
        val boardWidth = o.getInt("w")
        val boardHeight = o.getInt("h")
        require(boardWidth in 4..100 && boardHeight in 4..100) {
            "Board dimensions out of allowed range (4..100)"
        }
        val refs = mutableListOf<LexiconRef>()
        val refArr = o.optJSONArray("lexRefs")
        if (refArr != null) {
            require(refArr.length() <= MAX_LEX_REFS) { "Too many lexicon references" }
            for (i in 0 until refArr.length()) {
                val ro = refArr.getJSONObject(i)
                refs.add(
                    LexiconRef(
                        id = ro.getString("id").take(64),
                        languageCode = ro.getString("lang").take(16),
                        displayName = Ruleset.sanitizeName(ro.getString("name")).take(80),
                        sha256 = ro.getString("sha").take(128),
                        isUserImported = ro.optBoolean("imp", false)
                    )
                )
            }
        }
        val customBonuses = LinkedHashMap<Coord, BonusSquareType>()
        val cbArr = o.optJSONArray("customBonuses")
        if (cbArr != null) {
            require(cbArr.length() <= minOf(MAX_CUSTOM_BONUSES, boardWidth * boardHeight)) {
                "Too many custom bonus overrides"
            }
            for (i in 0 until cbArr.length()) {
                val co = cbArr.getJSONObject(i)
                val x = co.getInt("x")
                val y = co.getInt("y")
                if (x !in 0 until boardWidth || y !in 0 until boardHeight) continue
                val b = runCatching { BonusSquareType.valueOf(co.getString("b")) }.getOrNull() ?: continue
                customBonuses[Coord(x, y)] = b
            }
        }
        val customTileSpecs = mutableListOf<TileSpec>()
        val ctArr = o.optJSONArray("customTiles")
        if (ctArr != null) {
            require(ctArr.length() <= MAX_CUSTOM_TILES) { "Too many custom tile specs" }
            for (i in 0 until ctArr.length()) {
                val to = ctArr.optJSONObject(i) ?: continue
                val count = to.optInt("c", 0).coerceIn(0, 10_000)
                if (count <= 0) continue
                val isBlank = to.optBoolean("b", false)
                if (isBlank) {
                    customTileSpecs.add(TileSpec("", count, 0, isBlank = true))
                } else {
                    val sym = to.optString("s", "").trim().take(8)
                    val pts = to.optInt("p", 1).coerceIn(0, 100)
                    if (sym.isNotEmpty()) {
                        customTileSpecs.add(TileSpec(sym, count, pts, isBlank = false))
                    }
                }
            }
        }
        val customTileDist = customTileSpecs
            .takeIf { specs -> specs.any { !it.isBlank && it.count > 0 } }
            ?.let { TileDistribution(it) }
        val sanitizedName = Ruleset.sanitizeName(o.getString("name")).take(80).ifBlank { "Custom Ruleset" }
        return Ruleset(
            id = o.getString("id").take(64),
            name = sanitizedName,
            boardWidth = boardWidth,
            boardHeight = boardHeight,
            topology = BoardTopology(o.getBoolean("wrapH"), o.getBoolean("wrapV")),
            bonusLayout = BonusLayoutSpec(
                kind = BonusLayoutKind.valueOf(o.getString("bonusKind")),
                geometricPattern = GeometricPattern.valueOf(o.getString("geo")),
                density = BonusDensityConfig(
                    doubleLetterRatio = o.getDouble("dl"),
                    tripleLetterRatio = o.getDouble("tl"),
                    doubleWordRatio = o.getDouble("dw"),
                    tripleWordRatio = o.getDouble("tw")
                ),
                seed = o.getLong("seed"),
                customOverrides = customBonuses
            ),
            languageCodes = decodeStringList(o.getJSONArray("langs"), maxItems = MAX_LEX_REFS),
            lexiconRefs = refs,
            splitDigraphsInMixedLanguage = o.optBoolean("splitDigraphs", true),
            autoScaleTileBag = o.optBoolean("autoScale", true),
            targetTileBagSize = if (o.has("bagTarget")) o.getInt("bagTarget") else null,
            customTileDistribution = customTileDist,
            rackSize = o.getInt("rackSize"),
            fullRackBonus = o.getInt("fullRackBonus"),
            minBagSizeForSwap = o.getInt("minSwap"),
            scorelessTurnsMultiplier = o.getInt("scorelessMult"),
            matchClock = MatchClockConfig(
                mode = MatchClockMode.valueOf(o.getString("clockMode")),
                perTurnSeconds = o.getInt("turnSec"),
                chessTotalSeconds = o.getInt("chessSec"),
                overtimePolicy = ChessOvertimePolicy.valueOf(o.getString("otPolicy")),
                overtimePenaltyPerMinute = o.getInt("otPen")
            ),
            wordOverrides = WordOverrideList(
                id = o.optString("ovId", "default").take(64),
                name = Ruleset.sanitizeName(o.optString("ovName", "Default")).take(64).ifBlank { "Default" },
                addedWords = decodeStringList(o.optJSONArray("added") ?: JSONArray(), maxItems = MAX_WORD_OVERRIDES).toSet(),
                bannedWords = decodeStringList(o.optJSONArray("banned") ?: JSONArray(), maxItems = MAX_WORD_OVERRIDES).toSet()
            ),
            overrideLock = o.optBoolean("ovLock", false),
            freePlayHonorRules = o.optBoolean("freePlay", false),
            challengePolicy = runCatching {
                ChallengePolicy.valueOf(o.optString("challengePolicy", ChallengePolicy.NONE.name))
            }.getOrDefault(ChallengePolicy.NONE),
            allowReverseHorizontal = o.optBoolean("allowReverseH", false),
            allowReverseVertical = o.optBoolean("allowReverseV", false),
            doubleBidirectionalWords = (o.optBoolean("allowReverseH", false) || o.optBoolean("allowReverseV", false)) &&
                o.optBoolean("doubleBidir", false),
            triplePalindromeWords = (o.optBoolean("allowReverseH", false) || o.optBoolean("allowReverseV", false)) &&
                o.optBoolean("triplePalin", false),
            allowStealBlank = o.optBoolean("stealBlank", false),
            mysteryBonusSquares = o.optBoolean("mysteryBonuses", false),
            handicapBlankDeficit = o.optInt("handicapDeficit", 0).coerceAtLeast(0),
            shiftyIntervalTurns = o.optInt("shiftyInterval", 0).let { if (it in 2..12) it else 0 },
            shiftyLineShiftsEnabled = o.optBoolean("shiftyLineShifts", true),
            shiftyRingRotationEnabled = o.optBoolean("shiftyRingRot", false),
            shiftyRingCenterOnly = o.optBoolean("shiftyRingCenter", false)
        )
    }

    private fun encodeSeat(s: PlayerSeat): JSONObject = JSONObject().apply {
        put("idx", s.seatIndex); put("id", s.playerId); put("name", s.displayName)
        put("kind", s.kind.name)
        if (s.aiTier != null) put("tier", s.aiTier)
        if (s.aiRunnerPeerId != null) put("runner", s.aiRunnerPeerId)
        if (s.kind == PlayerKind.AI && s.aiStyle != AiStyle.BALANCED) put("style", s.aiStyle.name)
        if (s.controlScope != SeatControlScope.THIS_DEVICE) put("scope", s.controlScope.name)
    }

    private fun decodeSeatList(arr: JSONArray): List<PlayerSeat> {
        require(arr.length() <= MAX_SEATS) { "Too many seats in wire payload" }
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val kind = PlayerKind.valueOf(o.getString("kind"))
            PlayerSeat(
                seatIndex = o.getInt("idx"),
                playerId = o.getString("id").take(128),
                displayName = Ruleset.sanitizeName(o.getString("name")).take(64).ifBlank { "Player" },
                kind = kind,
                aiTier = if (o.has("tier")) {
                    val raw = o.getInt("tier")
                    if (kind == PlayerKind.AI) raw.coerceIn(1, PlayerSeat.MAX_AI_LEVEL) else raw
                } else null,
                aiRunnerPeerId = o.optString("runner").take(128).takeIf { it.isNotEmpty() },
                aiStyle = o.optString("style").let { name -> AiStyle.entries.firstOrNull { it.name == name } } ?: AiStyle.BALANCED,
                controlScope = o.optString("scope").let { name ->
                    SeatControlScope.entries.firstOrNull { it.name == name }
                } ?: SeatControlScope.THIS_DEVICE
            )
        }
    }

    private fun encodeTurnRecord(r: TurnRecord): JSONObject = JSONObject().apply {
        put("turn", r.turnNumber); put("seat", r.seatIndex); put("pid", r.playerId)
        put("delta", r.scoreDelta); put("ts", r.timestampEpochMs); put("sig", r.signatureHex)
        when (val a = r.action) {
            is TurnAction.PlayWords -> {
                put("act", "PLAY")
                put("pl", JSONArray().apply {
                    a.placements.forEach { p ->
                        put(JSONObject().apply {
                            put("x", p.coord.x); put("y", p.coord.y); put("tid", p.tileId)
                            if (p.assignedBlankSymbol != null) put("blk", p.assignedBlankSymbol)
                        })
                    }
                })
                put("loops", JSONObject().apply { a.chosenLoopStarts.forEach { (k, v) -> put(k, v) } })
                if (a.blankExchanges.isNotEmpty()) {
                    put("bx", JSONArray().apply {
                        a.blankExchanges.forEach { bx ->
                            put(JSONObject().apply {
                                put("x", bx.boardCoord.x); put("y", bx.boardCoord.y); put("tid", bx.rackTileId)
                            })
                        }
                    })
                }
            }
            is TurnAction.TileSwap -> {
                put("act", "SWAP")
                put("ids", JSONArray(a.tileIds))
            }
            is TurnAction.Pass -> put("act", "PASS")
            is TurnAction.Resign -> put("act", "RESIGN")
        }
        put("words", JSONArray().apply {
            r.formedWords.forEach { w ->
                put(JSONObject().apply {
                    put("w", w.word); put("ax", w.axis.name); put("s", w.score); put("loop", w.isClosedLoop)
                    if (w.isReversed) put("rev", true)
                    if (w.bidirectionalBonus != BidirectionalWordBonus.NONE) put("bb", w.bidirectionalBonus.name)
                    if (!w.reverseWord.isNullOrEmpty()) put("rw", w.reverseWord)
                    if (w.coords.isNotEmpty()) {
                        put("cs", JSONArray().apply {
                            w.coords.forEach { c -> put(JSONObject().apply { put("x", c.x); put("y", c.y) }) }
                        })
                    }
                    if (w.tileSnapshots.isNotEmpty()) {
                        put("ts", JSONArray().apply {
                            w.tileSnapshots.forEach { ts ->
                                put(JSONObject().apply {
                                    put("x", ts.coord.x); put("y", ts.coord.y)
                                    put("id", ts.tileId); put("s", ts.symbol); put("p", ts.points)
                                    if (ts.isBlank) put("b", true)
                                    ts.bonusApplied?.let { put("bn", it.name) }
                                })
                            }
                        })
                    }
                })
            }
        })
    }

    private fun decodeTurnRecord(o: JSONObject): TurnRecord {
        val action: TurnAction = when (o.getString("act")) {
            "PLAY" -> {
                val arr = o.getJSONArray("pl")
                require(arr.length() <= MAX_PLACEMENTS_PER_TURN) { "Too many placements in turn record" }
                val placements = (0 until arr.length()).map { i ->
                    val po = arr.getJSONObject(i)
                    TilePlacementInput(
                        coord = Coord(po.getInt("x"), po.getInt("y")),
                        tileId = po.getInt("tid"),
                        assignedBlankSymbol = po.optString("blk").take(8).takeIf { it.isNotEmpty() }
                    )
                }
                val loops = HashMap<String, Int>()
                val lo = o.optJSONObject("loops")
                if (lo != null) {
                    require(lo.length() <= MAX_PLACEMENTS_PER_TURN) { "Too many loop choices in turn record" }
                    lo.keys().forEach { k -> loops[k] = lo.getInt(k) }
                }
                val exchanges = mutableListOf<BlankExchange>()
                val bxArr = o.optJSONArray("bx")
                if (bxArr != null) {
                    require(bxArr.length() <= MAX_PLACEMENTS_PER_TURN) { "Too many blank exchanges in turn record" }
                    for (i in 0 until bxArr.length()) {
                        val bo = bxArr.getJSONObject(i)
                        exchanges += BlankExchange(Coord(bo.getInt("x"), bo.getInt("y")), bo.getInt("tid"))
                    }
                }
                TurnAction.PlayWords(placements, loops, exchanges)
            }
            "SWAP" -> TurnAction.TileSwap(decodeIntList(o.getJSONArray("ids"), maxItems = MAX_PLACEMENTS_PER_TURN))
            "PASS" -> TurnAction.Pass
            "RESIGN" -> TurnAction.Resign
            else -> TurnAction.Pass
        }
        val words = mutableListOf<FormedWord>()
        val wa = o.optJSONArray("words")
        if (wa != null) {
            require(wa.length() <= MAX_PLACEMENTS_PER_TURN * 2) { "Too many formed words in turn record" }
            for (i in 0 until wa.length()) {
                val wo = wa.getJSONObject(i)
                val coords = buildList {
                    wo.optJSONArray("cs")?.let { ca ->
                        require(ca.length() <= 128) { "Too many word coords" }
                        for (k in 0 until ca.length()) {
                            val co = ca.getJSONObject(k)
                            add(Coord(co.getInt("x"), co.getInt("y")))
                        }
                    }
                }
                val tileSnaps = buildList {
                    wo.optJSONArray("ts")?.let { ta ->
                        require(ta.length() <= 128) { "Too many word tile snapshots" }
                        for (k in 0 until ta.length()) {
                            val to = ta.getJSONObject(k)
                            add(
                                FormedWordTile(
                                    coord = Coord(to.getInt("x"), to.getInt("y")),
                                    tileId = to.optInt("id", -1),
                                    symbol = to.optString("s", "").take(8),
                                    points = to.optInt("p", 0),
                                    isBlank = to.optBoolean("b", false),
                                    bonusApplied = to.optString("bn", "").take(24).takeIf { it.isNotEmpty() }
                                        ?.let { runCatching { BonusSquareType.valueOf(it) }.getOrNull() }
                                )
                            )
                        }
                    }
                }
                words.add(
                    FormedWord(
                        word = wo.getString("w").take(128),
                        axis = Axis.valueOf(wo.getString("ax")),
                        coords = coords,
                        score = wo.getInt("s"),
                        isClosedLoop = wo.optBoolean("loop", false),
                        isReversed = wo.optBoolean("rev", false),
                        bidirectionalBonus = runCatching {
                            BidirectionalWordBonus.valueOf(wo.optString("bb", BidirectionalWordBonus.NONE.name))
                        }.getOrDefault(BidirectionalWordBonus.NONE),
                        reverseWord = wo.optString("rw").take(128).takeIf { it.isNotEmpty() },
                        tileSnapshots = tileSnaps
                    )
                )
            }
        }
        return TurnRecord(
            turnNumber = o.getInt("turn"),
            seatIndex = o.getInt("seat"),
            playerId = o.getString("pid").take(128),
            action = action,
            formedWords = words,
            scoreDelta = o.getInt("delta"),
            timestampEpochMs = o.getLong("ts"),
            signatureHex = o.optString("sig", "").take(256)
        )
    }

    /** A Mental Poker step's proof; bounded by the frame size, so it is only checked for shape here. */
    private fun optProof(root: JSONObject): String? =
        root.optString("pf", "").ifBlank { null }?.also {
            require(it.length <= MAX_WIRE_BYTES) { "Wire proof exceeds safe size limit" }
        }

    private fun decodeStringList(a: JSONArray, maxItems: Int = MAX_DECK_SLOTS): List<String> {
        require(a.length() <= maxItems) { "Wire list exceeds safe size limit ($maxItems)" }
        return (0 until a.length()).map { a.getString(it) }
    }

    private fun decodeIntList(a: JSONArray, maxItems: Int = MAX_DECK_SLOTS): List<Int> {
        require(a.length() <= maxItems) { "Wire integer list exceeds safe size limit ($maxItems)" }
        return (0 until a.length()).map { a.getInt(it) }
    }

    private fun decodeStringMap(o: JSONObject, maxEntries: Int = MAX_MAP_ENTRIES): Map<String, String> {
        require(o.length() <= maxEntries) { "Wire map exceeds safe size limit ($maxEntries)" }
        return buildMap { o.keys().forEach { k -> put(k, o.getString(k)) } }
    }

    private fun decodeIntStringMap(o: JSONObject, maxEntries: Int = MAX_MAP_ENTRIES): Map<Int, String> {
        require(o.length() <= maxEntries) { "Wire int-string map exceeds safe size limit ($maxEntries)" }
        return buildMap { o.keys().forEach { k -> put(k.toInt(), o.getString(k)) } }
    }

    private fun decodeIntIntMap(o: JSONObject, maxEntries: Int = MAX_MAP_ENTRIES): Map<Int, Int> {
        require(o.length() <= maxEntries) { "Wire int-int map exceeds safe size limit ($maxEntries)" }
        return buildMap { o.keys().forEach { k -> put(k.toInt(), o.getInt(k)) } }
    }
}
