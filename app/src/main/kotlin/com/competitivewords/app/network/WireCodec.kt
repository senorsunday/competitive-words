package com.competitivewords.app.network

import com.competitivewords.core.model.*
import com.competitivewords.core.protocol.PeerMessage
import org.json.JSONArray
import org.json.JSONObject

/**
 * Dependency-free JSON wire codec (using Android's built-in org.json) for transmitting
 * PeerMessage envelopes across Nearby Connections, LAN TCP sockets, and RemoteRelayTransport.
 */
object WireCodec {

    fun encode(msg: PeerMessage): ByteArray {
        val root = JSONObject()
        when (msg) {
            is PeerMessage.LobbyHello -> {
                root.put("t", "hello")
                root.put("peerId", msg.peerId)
                root.put("name", msg.displayName)
                root.put("checksums", JSONObject(msg.lexiconChecksums))
            }
            is PeerMessage.RulesetSync -> {
                root.put("t", "ruleset")
                root.put("matchId", msg.matchId)
                root.put("ruleset", encodeRuleset(msg.ruleset))
                root.put("seats", JSONArray().apply { msg.seats.forEach { put(encodeSeat(it)) } })
            }
            is PeerMessage.ShuffleDeckStep -> {
                root.put("t", "mp_shuffle")
                root.put("matchId", msg.matchId)
                root.put("step", msg.stepIndex)
                root.put("deck", JSONArray(msg.encryptedDeckHex))
            }
            is PeerMessage.LockSlotsStep -> {
                root.put("t", "mp_lock")
                root.put("matchId", msg.matchId)
                root.put("step", msg.stepIndex)
                root.put("slots", JSONArray(msg.slotIds))
                root.put("deck", JSONArray(msg.lockedDeckHex))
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
            }
            is PeerMessage.SwapShuffleStep -> {
                root.put("t", "mp_swap_sh")
                root.put("matchId", msg.matchId)
                root.put("seat", msg.swapperSeatIndex)
                root.put("pool", JSONArray(msg.poolSlotIds))
                root.put("step", msg.stepIndex)
                root.put("deck", JSONArray(msg.shuffledHex))
            }
            is PeerMessage.SwapLockStep -> {
                root.put("t", "mp_swap_lk")
                root.put("matchId", msg.matchId)
                root.put("seat", msg.swapperSeatIndex)
                root.put("slots", JSONArray(msg.newSlotIds))
                root.put("step", msg.stepIndex)
                root.put("deck", JSONArray(msg.lockedHex))
            }
            is PeerMessage.SignedTurnBroadcast -> {
                root.put("t", "turn")
                root.put("matchId", msg.matchId)
                root.put("record", encodeTurnRecord(msg.record))
                root.put("revealKeys", JSONObject().apply { msg.playedSlotRevealKeysHex.forEach { (k, v) -> put(k.toString(), v) } })
                root.put("tileSlots", JSONObject().apply { msg.playedTileSlots.forEach { (k, v) -> put(k.toString(), v) } })
                root.put("drawn", msg.drawnCount)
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
            }
            is PeerMessage.AckFrame -> {
                root.put("t", "ack")
                root.put("seq", msg.seqId)
                root.put("ok", msg.ok)
            }
            is PeerMessage.TurnStateSync -> {
                root.put("t", "turn_sync")
                root.put("matchId", msg.matchId)
                root.put("turn", msg.turnNumber)
                root.put("code", msg.encodedTurnCode)
            }
        }
        return root.toString().toByteArray(Charsets.UTF_8)
    }

    fun decode(bytes: ByteArray): PeerMessage {
        val root = JSONObject(bytes.toString(Charsets.UTF_8))
        return when (val type = root.getString("t")) {
            "hello" -> PeerMessage.LobbyHello(
                peerId = root.getString("peerId"),
                displayName = root.getString("name"),
                lexiconChecksums = decodeStringMap(root.getJSONObject("checksums"))
            )
            "ruleset" -> PeerMessage.RulesetSync(
                matchId = root.getString("matchId"),
                ruleset = decodeRuleset(root.getJSONObject("ruleset")),
                seats = decodeSeatList(root.getJSONArray("seats"))
            )
            "mp_shuffle" -> PeerMessage.ShuffleDeckStep(
                matchId = root.getString("matchId"),
                stepIndex = root.getInt("step"),
                encryptedDeckHex = decodeStringList(root.getJSONArray("deck"))
            )
            "mp_lock" -> PeerMessage.LockSlotsStep(
                matchId = root.getString("matchId"),
                stepIndex = root.getInt("step"),
                slotIds = decodeIntList(root.getJSONArray("slots")),
                lockedDeckHex = decodeStringList(root.getJSONArray("deck"))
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
                remaskedHex = decodeStringList(root.getJSONArray("deck"))
            )
            "mp_swap_sh" -> PeerMessage.SwapShuffleStep(
                matchId = root.getString("matchId"),
                swapperSeatIndex = root.getInt("seat"),
                poolSlotIds = decodeIntList(root.getJSONArray("pool")),
                stepIndex = root.getInt("step"),
                shuffledHex = decodeStringList(root.getJSONArray("deck"))
            )
            "mp_swap_lk" -> PeerMessage.SwapLockStep(
                matchId = root.getString("matchId"),
                swapperSeatIndex = root.getInt("seat"),
                newSlotIds = decodeIntList(root.getJSONArray("slots")),
                stepIndex = root.getInt("step"),
                lockedHex = decodeStringList(root.getJSONArray("deck"))
            )
            "turn" -> PeerMessage.SignedTurnBroadcast(
                matchId = root.getString("matchId"),
                record = decodeTurnRecord(root.getJSONObject("record")),
                playedSlotRevealKeysHex = decodeIntStringMap(root.getJSONObject("revealKeys")),
                playedTileSlots = decodeIntIntMap(root.getJSONObject("tileSlots")),
                drawnCount = root.getInt("drawn")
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
                payloadBase64 = root.getString("p")
            )
            "ack" -> PeerMessage.AckFrame(
                seqId = root.getLong("seq"),
                ok = root.optBoolean("ok", true)
            )
            "turn_sync" -> PeerMessage.TurnStateSync(
                matchId = root.getString("matchId"),
                turnNumber = root.getInt("turn"),
                encodedTurnCode = root.getString("code")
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
    }

    fun decodeRuleset(o: JSONObject): Ruleset {
        val refs = mutableListOf<LexiconRef>()
        val refArr = o.optJSONArray("lexRefs")
        if (refArr != null) {
            for (i in 0 until refArr.length()) {
                val ro = refArr.getJSONObject(i)
                refs.add(
                    LexiconRef(
                        id = ro.getString("id"),
                        languageCode = ro.getString("lang"),
                        displayName = ro.getString("name"),
                        sha256 = ro.getString("sha"),
                        isUserImported = ro.optBoolean("imp", false)
                    )
                )
            }
        }
        val customBonuses = LinkedHashMap<Coord, BonusSquareType>()
        val cbArr = o.optJSONArray("customBonuses")
        if (cbArr != null) {
            for (i in 0 until cbArr.length()) {
                val co = cbArr.getJSONObject(i)
                val b = runCatching { BonusSquareType.valueOf(co.getString("b")) }.getOrNull() ?: continue
                customBonuses[Coord(co.getInt("x"), co.getInt("y"))] = b
            }
        }
        val customTileSpecs = mutableListOf<TileSpec>()
        val ctArr = o.optJSONArray("customTiles")
        if (ctArr != null) {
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
        return Ruleset(
            id = o.getString("id"),
            name = o.getString("name"),
            boardWidth = o.getInt("w"),
            boardHeight = o.getInt("h"),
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
            languageCodes = decodeStringList(o.getJSONArray("langs")),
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
                id = o.optString("ovId", "default"),
                name = o.optString("ovName", "Default"),
                addedWords = decodeStringList(o.optJSONArray("added") ?: JSONArray()).toSet(),
                bannedWords = decodeStringList(o.optJSONArray("banned") ?: JSONArray()).toSet()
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
            handicapBlankDeficit = o.optInt("handicapDeficit", 0).coerceAtLeast(0)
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

    private fun decodeSeatList(arr: JSONArray): List<PlayerSeat> = (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        val kind = PlayerKind.valueOf(o.getString("kind"))
        PlayerSeat(
            seatIndex = o.getInt("idx"),
            playerId = o.getString("id"),
            displayName = o.getString("name"),
            kind = kind,
            aiTier = if (o.has("tier")) {
                val raw = o.getInt("tier")
                if (kind == PlayerKind.AI) raw.coerceIn(1, PlayerSeat.MAX_AI_LEVEL) else raw
            } else null,
            aiRunnerPeerId = o.optString("runner").takeIf { it.isNotEmpty() },
            aiStyle = o.optString("style").let { name -> AiStyle.entries.firstOrNull { it.name == name } } ?: AiStyle.BALANCED,
            controlScope = o.optString("scope").let { name ->
                SeatControlScope.entries.firstOrNull { it.name == name }
            } ?: SeatControlScope.THIS_DEVICE
        )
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
                })
            }
        })
    }

    private fun decodeTurnRecord(o: JSONObject): TurnRecord {
        val action: TurnAction = when (o.getString("act")) {
            "PLAY" -> {
                val arr = o.getJSONArray("pl")
                val placements = (0 until arr.length()).map { i ->
                    val po = arr.getJSONObject(i)
                    TilePlacementInput(
                        coord = Coord(po.getInt("x"), po.getInt("y")),
                        tileId = po.getInt("tid"),
                        assignedBlankSymbol = po.optString("blk").takeIf { it.isNotEmpty() }
                    )
                }
                val loops = HashMap<String, Int>()
                val lo = o.optJSONObject("loops")
                if (lo != null) lo.keys().forEach { k -> loops[k] = lo.getInt(k) }
                val exchanges = mutableListOf<BlankExchange>()
                val bxArr = o.optJSONArray("bx")
                if (bxArr != null) {
                    for (i in 0 until bxArr.length()) {
                        val bo = bxArr.getJSONObject(i)
                        exchanges += BlankExchange(Coord(bo.getInt("x"), bo.getInt("y")), bo.getInt("tid"))
                    }
                }
                TurnAction.PlayWords(placements, loops, exchanges)
            }
            "SWAP" -> TurnAction.TileSwap(decodeIntList(o.getJSONArray("ids")))
            "PASS" -> TurnAction.Pass
            "RESIGN" -> TurnAction.Resign
            else -> TurnAction.Pass
        }
        val words = mutableListOf<FormedWord>()
        val wa = o.optJSONArray("words")
        if (wa != null) {
            for (i in 0 until wa.length()) {
                val wo = wa.getJSONObject(i)
                words.add(
                    FormedWord(
                        word = wo.getString("w"),
                        axis = Axis.valueOf(wo.getString("ax")),
                        coords = emptyList(),
                        score = wo.getInt("s"),
                        isClosedLoop = wo.optBoolean("loop", false),
                        isReversed = wo.optBoolean("rev", false),
                        bidirectionalBonus = runCatching {
                            BidirectionalWordBonus.valueOf(wo.optString("bb", BidirectionalWordBonus.NONE.name))
                        }.getOrDefault(BidirectionalWordBonus.NONE),
                        reverseWord = wo.optString("rw").takeIf { it.isNotEmpty() }
                    )
                )
            }
        }
        return TurnRecord(
            turnNumber = o.getInt("turn"),
            seatIndex = o.getInt("seat"),
            playerId = o.getString("pid"),
            action = action,
            formedWords = words,
            scoreDelta = o.getInt("delta"),
            timestampEpochMs = o.getLong("ts"),
            signatureHex = o.optString("sig", "")
        )
    }

    private fun decodeStringList(a: JSONArray): List<String> = (0 until a.length()).map { a.getString(it) }
    private fun decodeIntList(a: JSONArray): List<Int> = (0 until a.length()).map { a.getInt(it) }
    private fun decodeStringMap(o: JSONObject): Map<String, String> = buildMap { o.keys().forEach { k -> put(k, o.getString(k)) } }
    private fun decodeIntStringMap(o: JSONObject): Map<Int, String> = buildMap { o.keys().forEach { k -> put(k.toInt(), o.getString(k)) } }
    private fun decodeIntIntMap(o: JSONObject): Map<Int, Int> = buildMap { o.keys().forEach { k -> put(k.toInt(), o.getInt(k)) } }
}
