package com.competitivewords.app.firebase

import com.competitivewords.core.engine.FreeForAllEngine
import com.competitivewords.core.engine.FreeForAllEngine.EventKind
import com.competitivewords.core.engine.FreeForAllEngine.FreeForAllEvent
import com.competitivewords.core.engine.FreeForAllEngine.FreeForAllSession
import com.competitivewords.core.model.*
import org.json.JSONArray
import org.json.JSONObject

/**
 * Compact JSON serializer/deserializer for real-time Cloud Multiplayer [FreeForAllSession] snapshots
 * stored in `/rooms/{roomId}/snapshots/latest`.
 */
object FreeForAllSessionCodec {

    const val FFA_RULESET_PREFIX = "FFA · "
    private const val FORMAT_MARKER = "cw_ffa_v1"

    fun isFfaRoomRuleset(rulesetName: String): Boolean = rulesetName.startsWith(FFA_RULESET_PREFIX)

    fun buildScoresSummary(session: FreeForAllSession): String {
        return session.seats.joinToString(" · ") { seat ->
            val sc = session.scores[seat.seatIndex] ?: 0
            "${seat.displayName.take(14)}: $sc"
        }.take(200)
    }

    fun encode(session: FreeForAllSession): String =
        encodeInternal(session, recipientSeatIndex = null)

    /**
     * Encodes a snapshot for a specific peer in Same-Room / P2P multiplayer.
     * While a match is in progress, only [recipientSeatIndex]'s rack is included and the tile bag
     * letters are replaced with anonymous count-preserving placeholders so opponents cannot inspect
     * hidden racks or draw order.
     */
    fun encodeForPeer(session: FreeForAllSession, recipientSeatIndex: Int?): String =
        encodeInternal(session, recipientSeatIndex = recipientSeatIndex)

    private fun encodeInternal(session: FreeForAllSession, recipientSeatIndex: Int?): String {
        val redactSecrets = recipientSeatIndex != null && !session.isFinished
        val root = JSONObject()
        root.put("fmt", FORMAT_MARKER)
        root.put("sessionId", session.sessionId)
        root.put("growingBoard", session.growingBoard)
        root.put("growingStageIndex", session.growingStageIndex)
        root.put("nextTileId", session.nextTileId)
        root.put("boardVersion", session.boardVersion)
        root.put("elapsedMillis", session.elapsedMillis)
        root.put("isFinished", session.isFinished)
        session.endReason?.let { root.put("endReason", it) }
        root.put("peakBoardSize", session.peakBoardSize)
        root.put("languageThresholdScale", session.languageThresholdScale)

        // Ruleset summary
        val rs = JSONObject().apply {
            put("id", session.ruleset.id)
            put("name", session.ruleset.name)
            put("boardWidth", session.board.width)
            put("boardHeight", session.board.height)
            put("rackSize", session.ruleset.rackSize)
            put("fullRackBonus", session.ruleset.fullRackBonus)
            put("allowStealBlank", session.ruleset.allowStealBlank)
            put("mysteryBonuses", session.ruleset.mysteryBonusSquares)
            put("allowReverseH", session.ruleset.allowReverseHorizontal)
            put("allowReverseV", session.ruleset.allowReverseVertical)
            put("doubleBidir", session.ruleset.doubleBidirectionalWords)
            put("triplePal", session.ruleset.triplePalindromeWords)
            put("wrapH", session.board.topology.wrapHorizontal)
            put("wrapV", session.board.topology.wrapVertical)
            put("langs", JSONArray(session.ruleset.languageCodes))
            put("lexIds", JSONArray(session.ruleset.lexiconRefs.map { it.id }))
        }
        root.put("ruleset", rs)

        // Board
        val boardObj = JSONObject().apply {
            put("w", session.board.width)
            put("h", session.board.height)
            val bonusArr = JSONArray()
            session.board.bonusSquares.forEach { (c, b) ->
                if (b != BonusSquareType.NONE) {
                    bonusArr.put(JSONArray().put(c.x).put(c.y).put(b.name))
                }
            }
            put("bonuses", bonusArr)

            val placedArr = JSONArray()
            session.board.placedTiles.values.forEach { pt ->
                placedArr.put(
                    JSONObject().apply {
                        put("x", pt.coord.x)
                        put("y", pt.coord.y)
                        put("t", pt.placedOnTurn)
                        put("tile", encodeTile(pt.tile))
                    }
                )
            }
            put("placed", placedArr)
        }
        root.put("board", boardObj)

        // Seats
        val seatsArr = JSONArray()
        session.seats.forEach { s ->
            seatsArr.put(
                JSONObject().apply {
                    put("i", s.seatIndex)
                    put("id", s.playerId)
                    put("n", s.displayName)
                    put("k", s.kind.name)
                    s.aiTier?.let { put("at", it) }
                    if (s.kind == PlayerKind.AI) put("as", s.aiStyle.name)
                }
            )
        }
        root.put("seats", seatsArr)

        // Racks (redacted for other seats when encoding for a specific peer during an active match)
        val racksObj = JSONObject()
        session.racks.forEach { (seatIdx, tiles) ->
            val arr = JSONArray()
            if (!redactSecrets || seatIdx == recipientSeatIndex) {
                tiles.forEach { arr.put(encodeTile(it)) }
            }
            racksObj.put(seatIdx.toString(), arr)
        }
        root.put("racks", racksObj)

        // Scores
        val scoresObj = JSONObject()
        session.scores.forEach { (seatIdx, sc) -> scoresObj.put(seatIdx.toString(), sc) }
        root.put("scores", scoresObj)

        // Penalties
        val penObj = JSONObject()
        session.endgameRackPenalties.forEach { (seatIdx, p) -> penObj.put(seatIdx.toString(), p) }
        root.put("penalties", penObj)

        // Tile bag (count-preserving anonymous placeholders when encoding for a peer during an active match)
        val bagArr = JSONArray()
        if (redactSecrets) {
            for (i in session.tileBag.indices) {
                bagArr.put(encodeTile(Tile(id = -(i + 1), symbol = "?", points = 0, isBlank = false)))
            }
        } else {
            session.tileBag.forEach { bagArr.put(encodeTile(it)) }
        }
        root.put("bag", bagArr)

        // Recent events
        val eventsArr = JSONArray()
        session.recentEvents.takeLast(FreeForAllEngine.MAX_RECENT_EVENTS).forEach { ev ->
            eventsArr.put(
                JSONObject().apply {
                    put("seq", ev.sequenceNumber)
                    put("s", ev.seatIndex)
                    put("a", ev.actorName)
                    put("k", ev.kind.name)
                    put("w", ev.summaryWord)
                    put("d", ev.scoreDelta)
                    put("ef", ev.boardExpandedFrom)
                    put("et", ev.boardExpandedTo)
                }
            )
        }
        root.put("events", eventsArr)

        // Turn history (keep compact for replay & last-move highlight)
        val histArr = JSONArray()
        session.turnHistory.takeLast(80).forEach { rec ->
            val recObj = JSONObject().apply {
                put("tn", rec.turnNumber)
                put("s", rec.seatIndex)
                put("pid", rec.playerId)
                put("sd", rec.scoreDelta)
                put("ts", rec.timestampEpochMs)
                when (val a = rec.action) {
                    is TurnAction.PlayWords -> {
                        put("at", "play")
                        val pArr = JSONArray()
                        a.placements.forEach { p ->
                            pArr.put(
                                JSONObject().apply {
                                    put("x", p.coord.x)
                                    put("y", p.coord.y)
                                    put("tid", p.tileId)
                                    p.assignedBlankSymbol?.let { put("bs", it) }
                                }
                            )
                        }
                        put("pl", pArr)
                        if (a.blankExchanges.isNotEmpty()) {
                            val bxArr = JSONArray()
                            a.blankExchanges.forEach { ex ->
                                bxArr.put(
                                    JSONObject().apply {
                                        put("x", ex.boardCoord.x)
                                        put("y", ex.boardCoord.y)
                                        put("tid", ex.rackTileId)
                                    }
                                )
                            }
                            put("bx", bxArr)
                        }
                        val wArr = JSONArray()
                        rec.formedWords.forEach { fw ->
                            wArr.put(
                                JSONObject().apply {
                                    put("w", fw.word)
                                    put("sc", fw.score)
                                    put("ax", fw.axis.name)
                                    val cArr = JSONArray()
                                    fw.coords.forEach { c -> cArr.put(JSONArray().put(c.x).put(c.y)) }
                                    put("cs", cArr)
                                    if (fw.tileSnapshots.isNotEmpty()) {
                                        val tsArr = JSONArray()
                                        fw.tileSnapshots.forEach { ts ->
                                            tsArr.put(
                                                JSONObject().apply {
                                                    put("x", ts.coord.x); put("y", ts.coord.y)
                                                    put("id", ts.tileId); put("s", ts.symbol); put("p", ts.points)
                                                    if (ts.isBlank) put("b", true)
                                                    ts.bonusApplied?.let { put("bn", it.name) }
                                                }
                                            )
                                        }
                                        put("ts", tsArr)
                                    }
                                }
                            )
                        }
                        put("fw", wArr)
                    }
                    is TurnAction.TileSwap -> {
                        put("at", "swap")
                        put("tids", JSONArray(a.tileIds))
                    }
                    is TurnAction.Pass -> put("at", "pass")
                    is TurnAction.Resign -> put("at", "resign")
                }
            }
            histArr.put(recObj)
        }
        root.put("hist", histArr)

        return root.toString()
    }

    fun decode(json: String, fallbackRuleset: Ruleset): FreeForAllSession? {
        if (json.length > 512_000) return null
        return runCatching {
            val root = JSONObject(json)
            if (root.optString("fmt") != FORMAT_MARKER) return null

            val sessionId = root.getString("sessionId").take(128)
            val growingBoard = root.optBoolean("growingBoard", false)
            val growingStageIndex = root.optInt("growingStageIndex", 0).coerceIn(0, 16)
            val nextTileId = root.optInt("nextTileId", 200)
            val boardVersion = root.optInt("boardVersion", 0).coerceAtLeast(0)
            val elapsedMillis = root.optLong("elapsedMillis", 0L).coerceAtLeast(0L)
            val isFinished = root.optBoolean("isFinished", false)
            val endReason = root.optString("endReason", "").take(160).takeIf { it.isNotEmpty() }
            val peakBoardSize = root.optInt("peakBoardSize", 11).coerceIn(1, 25)
            val langScale = root.optDouble("languageThresholdScale", 1.0)
                .takeIf { it.isFinite() && it > 0.0 } ?: 1.0

            val rsObj = root.getJSONObject("ruleset")
            val bObj = root.getJSONObject("board")
            val w = bObj.getInt("w")
            val h = bObj.getInt("h")
            if (w !in 1..25 || h !in 1..25) return null
            val topology = BoardTopology(
                wrapHorizontal = rsObj.optBoolean("wrapH", false),
                wrapVertical = rsObj.optBoolean("wrapV", false)
            )
            val langs = mutableListOf<String>()
            val langsArr = rsObj.optJSONArray("langs")
            if (langsArr != null) {
                if (langsArr.length() > 8) return null
                for (i in 0 until langsArr.length()) langs.add(langsArr.getString(i).take(24))
            }
            val lexRefs = mutableListOf<LexiconRef>()
            val lexArr = rsObj.optJSONArray("lexIds")
            if (lexArr != null) {
                if (lexArr.length() > 16) return null
                for (i in 0 until lexArr.length()) {
                    val id = lexArr.getString(i).take(64)
                    val matched = fallbackRuleset.lexiconRefs.firstOrNull { it.id == id }
                    lexRefs.add(
                        matched ?: LexiconRef(
                            id = id,
                            languageCode = langs.firstOrNull() ?: "en",
                            displayName = id,
                            sha256 = ""
                        )
                    )
                }
            }
            val safeRulesetName = Ruleset.sanitizeName(rsObj.optString("name", fallbackRuleset.name))
                .ifBlank { fallbackRuleset.name }
            val ruleset = fallbackRuleset.copy(
                id = rsObj.optString("id", "ffa_mp_${w}x${h}").take(64),
                name = safeRulesetName,
                boardWidth = w,
                boardHeight = h,
                topology = topology,
                rackSize = rsObj.optInt("rackSize", fallbackRuleset.rackSize).coerceIn(1, 16),
                fullRackBonus = rsObj.optInt("fullRackBonus", fallbackRuleset.fullRackBonus).coerceIn(0, 500),
                allowStealBlank = rsObj.optBoolean("allowStealBlank", true),
                mysteryBonusSquares = rsObj.optBoolean("mysteryBonuses", fallbackRuleset.mysteryBonusSquares),
                allowReverseHorizontal = rsObj.optBoolean("allowReverseH", fallbackRuleset.allowReverseHorizontal),
                allowReverseVertical = rsObj.optBoolean("allowReverseV", fallbackRuleset.allowReverseVertical),
                doubleBidirectionalWords = rsObj.optBoolean("doubleBidir", fallbackRuleset.doubleBidirectionalWords),
                triplePalindromeWords = rsObj.optBoolean("triplePal", fallbackRuleset.triplePalindromeWords),
                languageCodes = langs.ifEmpty { fallbackRuleset.languageCodes },
                lexiconRefs = lexRefs.ifEmpty { fallbackRuleset.lexiconRefs },
                minBagSizeForSwap = 1,
                matchClock = MatchClockConfig(mode = MatchClockMode.NONE)
            )

            val maxCells = w * h
            val bonuses = LinkedHashMap<Coord, BonusSquareType>()
            val bonusArr = bObj.optJSONArray("bonuses")
            if (bonusArr != null) {
                if (bonusArr.length() > maxCells) return null
                for (i in 0 until bonusArr.length()) {
                    val row = bonusArr.getJSONArray(i)
                    val x = row.getInt(0)
                    val y = row.getInt(1)
                    if (x !in 0 until w || y !in 0 until h) return null
                    val bt = runCatching { BonusSquareType.valueOf(row.getString(2)) }.getOrNull() ?: continue
                    bonuses[Coord(x, y)] = bt
                }
            }

            val placed = LinkedHashMap<Coord, PlacedTile>()
            val placedArr = bObj.optJSONArray("placed")
            if (placedArr != null) {
                if (placedArr.length() > maxCells) return null
                for (i in 0 until placedArr.length()) {
                    val po = placedArr.getJSONObject(i)
                    val x = po.getInt("x")
                    val y = po.getInt("y")
                    if (x !in 0 until w || y !in 0 until h) return null
                    val c = Coord(x, y)
                    val t = decodeTile(po.getJSONObject("tile"))
                    placed[c] = PlacedTile(c, t, po.optInt("t", 1))
                }
            }

            val board = Board(
                width = w,
                height = h,
                topology = topology,
                startZone = StartZone.forDimensions(w, h),
                bonusSquares = bonuses,
                placedTiles = placed
            )

            val seats = mutableListOf<PlayerSeat>()
            val seatsArr = root.getJSONArray("seats")
            if (seatsArr.length() > 8) return null
            for (i in 0 until seatsArr.length()) {
                val so = seatsArr.getJSONObject(i)
                val seatKind = runCatching { PlayerKind.valueOf(so.optString("k", PlayerKind.HUMAN.name)) }
                    .getOrDefault(PlayerKind.HUMAN)
                val seatAiTier = if (seatKind == PlayerKind.AI) {
                    so.optInt("at", 6).coerceIn(1, PlayerSeat.MAX_AI_LEVEL)
                } else {
                    null
                }
                val seatAiStyle = runCatching { AiStyle.valueOf(so.optString("as", AiStyle.BALANCED.name)) }
                    .getOrDefault(AiStyle.BALANCED)
                seats.add(
                    PlayerSeat(
                        seatIndex = so.getInt("i"),
                        playerId = so.getString("id").take(128),
                        displayName = Ruleset.sanitizeName(so.getString("n")).take(24).ifBlank { "Player" },
                        kind = seatKind,
                        aiTier = seatAiTier,
                        aiStyle = seatAiStyle
                    )
                )
            }

            val racks = LinkedHashMap<Int, List<Tile>>()
            val racksObj = root.getJSONObject("racks")
            if (racksObj.length() > 8) return null
            val rackKeys = racksObj.keys()
            while (rackKeys.hasNext()) {
                val k = rackKeys.next()
                val arr = racksObj.getJSONArray(k)
                if (arr.length() > 32) return null
                val list = ArrayList<Tile>(arr.length())
                for (i in 0 until arr.length()) list.add(decodeTile(arr.getJSONObject(i)))
                racks[k.toInt()] = list
            }

            val scores = LinkedHashMap<Int, Int>()
            val scoresObj = root.getJSONObject("scores")
            if (scoresObj.length() > 8) return null
            val scoreKeys = scoresObj.keys()
            while (scoreKeys.hasNext()) {
                val k = scoreKeys.next()
                scores[k.toInt()] = scoresObj.getInt(k)
            }

            val penalties = LinkedHashMap<Int, Int>()
            val penObj = root.optJSONObject("penalties")
            if (penObj != null) {
                if (penObj.length() > 8) return null
                val penKeys = penObj.keys()
                while (penKeys.hasNext()) {
                    val k = penKeys.next()
                    penalties[k.toInt()] = penObj.getInt(k)
                }
            }

            val bag = mutableListOf<Tile>()
            val bagArr = root.getJSONArray("bag")
            if (bagArr.length() > 512) return null
            for (i in 0 until bagArr.length()) bag.add(decodeTile(bagArr.getJSONObject(i)))

            val events = mutableListOf<FreeForAllEvent>()
            val eventsArr = root.optJSONArray("events")
            if (eventsArr != null) {
                if (eventsArr.length() > 64) return null
                for (i in 0 until eventsArr.length()) {
                    val eo = eventsArr.getJSONObject(i)
                    events.add(
                        FreeForAllEvent(
                            sequenceNumber = eo.optInt("seq", i + 1),
                            seatIndex = eo.optInt("s", 0),
                            actorName = Ruleset.sanitizeName(eo.optString("a", "Player")).take(24).ifBlank { "Player" },
                            kind = runCatching { EventKind.valueOf(eo.optString("k", EventKind.WORD_PLAYED.name)) }
                                .getOrDefault(EventKind.WORD_PLAYED),
                            summaryWord = eo.optString("w", "").take(64),
                            scoreDelta = eo.optInt("d", 0),
                            boardExpandedFrom = eo.optInt("ef", 0),
                            boardExpandedTo = eo.optInt("et", 0)
                        )
                    )
                }
            }

            val history = mutableListOf<TurnRecord>()
            val histArr = root.optJSONArray("hist")
            if (histArr != null) {
                if (histArr.length() > 512) return null
                for (i in 0 until histArr.length()) {
                    val ho = histArr.getJSONObject(i)
                    val at = ho.optString("at", "pass")
                    val formed = mutableListOf<FormedWord>()
                    val action: TurnAction = when (at) {
                        "play" -> {
                            val pList = mutableListOf<TilePlacementInput>()
                            val pArr = ho.optJSONArray("pl")
                            if (pArr != null) {
                                if (pArr.length() > 32) return null
                                for (j in 0 until pArr.length()) {
                                    val po = pArr.getJSONObject(j)
                                    val px = po.getInt("x")
                                    val py = po.getInt("y")
                                    if (px !in 0 until w || py !in 0 until h) return null
                                    pList.add(
                                        TilePlacementInput(
                                            coord = Coord(px, py),
                                            tileId = po.getInt("tid"),
                                            assignedBlankSymbol = po.optString("bs", "").take(8).takeIf { it.isNotEmpty() }
                                        )
                                    )
                                }
                            }
                            val fwArr = ho.optJSONArray("fw")
                            if (fwArr != null) {
                                if (fwArr.length() > 32) return null
                                for (j in 0 until fwArr.length()) {
                                    val fwo = fwArr.getJSONObject(j)
                                    val cs = mutableListOf<Coord>()
                                    val cArr = fwo.optJSONArray("cs")
                                    if (cArr != null) {
                                        if (cArr.length() > 64) return null
                                        for (k in 0 until cArr.length()) {
                                            val pair = cArr.getJSONArray(k)
                                            cs.add(Coord(pair.getInt(0), pair.getInt(1)))
                                        }
                                    }
                                    val tileSnaps = mutableListOf<FormedWordTile>()
                                    val tsArr = fwo.optJSONArray("ts")
                                    if (tsArr != null) {
                                        if (tsArr.length() > 64) return null
                                        for (k in 0 until tsArr.length()) {
                                            val to = tsArr.getJSONObject(k)
                                            tileSnaps.add(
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
                                    formed.add(
                                        FormedWord(
                                            word = fwo.optString("w", "").take(64),
                                            axis = runCatching { Axis.valueOf(fwo.optString("ax", Axis.HORIZONTAL.name)) }
                                                .getOrDefault(Axis.HORIZONTAL),
                                            coords = cs,
                                            score = fwo.optInt("sc", 0),
                                            tileSnapshots = tileSnaps
                                        )
                                    )
                                }
                            }
                            val bxList = mutableListOf<BlankExchange>()
                            val bxArr = ho.optJSONArray("bx")
                            if (bxArr != null) {
                                if (bxArr.length() > 16) return null
                                for (j in 0 until bxArr.length()) {
                                    val bo = bxArr.getJSONObject(j)
                                    val bx = bo.getInt("x")
                                    val by = bo.getInt("y")
                                    if (bx !in 0 until w || by !in 0 until h) return null
                                    bxList.add(BlankExchange(Coord(bx, by), bo.getInt("tid")))
                                }
                            }
                            TurnAction.PlayWords(placements = pList, blankExchanges = bxList)
                        }
                        "swap" -> {
                            val ids = mutableListOf<Int>()
                            val tArr = ho.optJSONArray("tids")
                            if (tArr != null) {
                                if (tArr.length() > 32) return null
                                for (j in 0 until tArr.length()) ids.add(tArr.getInt(j))
                            }
                            TurnAction.TileSwap(ids)
                        }
                        "resign" -> TurnAction.Resign
                        else -> TurnAction.Pass
                    }
                    history.add(
                        TurnRecord(
                            turnNumber = ho.optInt("tn", i + 1),
                            seatIndex = ho.optInt("s", 0),
                            playerId = ho.optString("pid", "").take(128),
                            action = action,
                            formedWords = formed,
                            scoreDelta = ho.optInt("sd", 0),
                            timestampEpochMs = ho.optLong("ts", 0L)
                        )
                    )
                }
            }

            FreeForAllSession(
                sessionId = sessionId,
                ruleset = ruleset,
                growingBoard = growingBoard,
                growingStageIndex = growingStageIndex,
                board = board,
                seats = seats,
                racks = racks,
                scores = scores,
                tileBag = bag,
                nextTileId = nextTileId,
                turnHistory = history,
                boardVersion = boardVersion,
                elapsedMillis = elapsedMillis,
                botStates = emptyMap(),
                recentEvents = events,
                isFinished = isFinished,
                endReason = endReason,
                peakBoardSize = peakBoardSize,
                languageThresholdScale = langScale,
                endgameRackPenalties = penalties
            )
        }.getOrNull()
    }

    private fun encodeTile(tile: Tile): JSONObject = JSONObject().apply {
        put("id", tile.id)
        put("s", tile.symbol)
        put("p", tile.points)
        if (tile.isBlank) put("b", true)
        tile.assignedBlankSymbol?.let { put("a", it) }
    }

    private fun decodeTile(o: JSONObject): Tile = Tile(
        id = o.getInt("id"),
        symbol = o.optString("s", ""),
        points = o.optInt("p", 0),
        isBlank = o.optBoolean("b", false),
        assignedBlankSymbol = o.optString("a", "").takeIf { it.isNotEmpty() }
    )
}
