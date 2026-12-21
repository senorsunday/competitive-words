package com.competitivewords.app.data

import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.GrowingBoardEngine.BoardSlotState
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardSession
import com.competitivewords.core.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Metadata summary for a paused Growing Board session stored in its own mode/difficulty slot.
 */
data class SavedGrowingBoardSummary(
    val slotKey: String,
    val sessionId: String,
    val mode: GrowingBoardMode,
    val hardModeDecay: Boolean,
    val decayStyle: GrowingBoardEngine.DecayStyle =
        if (hardModeDecay) GrowingBoardEngine.DecayStyle.OUTER_RING else GrowingBoardEngine.DecayStyle.NONE,
    val boardSize: Int,
    val turnNumber: Int,
    val scoreSummary: Int,
    val decaySecondsRemaining: Int,
    val savedEpochMs: Long,
    val seatNames: List<String>
)

/**
 * Multi-slot persistence for in-progress Growing Board sessions.
 *
 * Each (mode, decay style) combination saves to its own atomic JSON file under
 * `growing_board_slots/<slotKey>.json`, allowing players to leave one Growing Board game paused
 * while starting and playing a different Growing Board mode or difficulty.
 *
 * Chase saves live in a separate `growing_board_chase_slots/` folder instead. App versions from
 * before Chase list and resume every `.json` file in `growing_board_slots/`, and they would read a
 * Chase save as an Outer-Ring Hard Mode game with a default start zone, so a rolled-back app could
 * continue it under different rules. Keeping Chase saves out of that folder means an older app
 * never sees them.
 */
/**
 * Serializes every read, write, move and delete of save slots across all storage instances, so a
 * clear, a delete, a Resume (which may migrate a Chase copy) and a save never interleave.
 */
private val STORAGE_LOCK = Any()

class GrowingBoardStorage(rootDir: File) {

    companion object {
        private const val MAX_SLOT_FILE_BYTES = 4 * 1024 * 1024L
        private val SLOT_KEY_REGEX = Regex("^[A-Za-z0-9_-]{1,64}$")
        private val CHASE_SLOT_SUFFIX =
            "_" + GrowingBoardEngine.storageSlotKey(GrowingBoardMode.SOLO, GrowingBoardEngine.DecayStyle.CHASE).substringAfterLast('_')

        internal fun encodeSessionJson(
            s: GrowingBoardSession,
            savedAt: Long = System.currentTimeMillis()
        ): JSONObject = encodeSessionImpl(s, savedAt)

        internal fun decodeSessionJson(o: JSONObject): GrowingBoardSession? =
            decodeSessionImpl(o)

        private fun encodeSessionImpl(s: GrowingBoardSession, savedAt: Long): JSONObject = JSONObject().apply {
            put("v", 1)
            put("savedAt", savedAt)
            put("sessionId", s.sessionId)
            put("mode", s.mode.name)
            put("showAllRacks", s.showAllRacks)
            put("activeSeat", s.activeSeatIndex)
            put("turnNumber", s.turnNumber)
            put("activeHasPlay", s.activePlayerHasWordPlay)
            put("isFinished", s.isFinished)
            put("hardModeDecay", s.hardModeDecay)
            put("decayStyle", s.effectiveDecayStyle.name)
            put("decaySec", s.decaySecondsRemaining)
            put("decayGraceSec", s.decayGraceSecondsRemaining)
            put("seatDecaySec", JSONObject().apply { s.seatDecaySeconds.forEach { (k, v) -> put(k.toString(), v) } })
            put("seatDecayGraceSec", JSONObject().apply { s.seatDecayGraceSeconds.forEach { (k, v) -> put(k.toString(), v) } })
            put("seatDecayLost", JSONObject().apply { s.seatDecayRingsLost.forEach { (k, v) -> put(k.toString(), v) } })
            put("seatCenterRadius", JSONObject().apply { s.seatCenterDecayRadius.forEach { (k, v) -> put(k.toString(), v) } })
            put("decayLost", s.decayRingsLost)
            put("voidedTiles", s.voidedTilesCount)
            put("peakSize", s.peakBoardSize)
            put("langScale", s.languageThresholdScale)
            put("endgamePenalties", JSONObject().apply { s.endgameRackPenalties.forEach { (k, v) -> put(k.toString(), v) } })

            // Ruleset essentials (Growing Board uses its own balanced ruleset; only language/lexicon vary)
            put("ruleset", JSONObject().apply {
                put("id", s.ruleset.id)
                put("name", s.ruleset.name)
                put("langs", JSONArray(s.ruleset.languageCodes))
                put("lexIds", JSONArray(s.ruleset.lexiconRefs.map { it.id }))
                put("lexLangs", JSONArray(s.ruleset.lexiconRefs.map { it.languageCode }))
                put("lexNames", JSONArray(s.ruleset.lexiconRefs.map { it.displayName }))
                // Content checksums let another device match an imported list it installed under its own ID.
                put("lexShas", JSONArray(s.ruleset.lexiconRefs.map { it.sha256 }))
                put("splitDigraphs", s.ruleset.splitDigraphsInMixedLanguage)
            })

            // Seats
            put("seats", JSONArray().apply {
                s.seats.forEach { seat ->
                    put(JSONObject().apply {
                        put("idx", seat.seatIndex)
                        put("pid", seat.playerId)
                        put("name", seat.displayName)
                        put("kind", seat.kind.name)
                        seat.aiTier?.let { put("aiTier", it) }
                        put("aiStyle", seat.aiStyle.name)
                    })
                }
            })

            // Scores, stages, racks
            put("scores", JSONObject().apply { s.scores.forEach { (k, v) -> put(k.toString(), v) } })
            put("playerStages", JSONObject().apply { s.playerStages.forEach { (k, v) -> put(k.toString(), v) } })
            put("racks", JSONObject().apply {
                s.racks.forEach { (k, tiles) ->
                    put(k.toString(), JSONArray().apply { tiles.forEach { put(encodeTileImpl(it)) } })
                }
            })

            // Shared board slot
            val slot = s.sharedSlot()
            put("slot", JSONObject().apply {
                put("stageIndex", slot.stageIndex)
                put("nextTileId", slot.nextTileId)
                put("consecSwaps", slot.consecutiveSwaps)
                put("seatConsecSwaps", JSONObject().apply {
                    slot.seatConsecutiveSwaps.forEach { (k, v) -> put(k.toString(), v) }
                })
                put("isFinished", slot.isFinished)
                put("decayedInset", slot.decayedRingInset)
                put("decayedCenterRadius", slot.decayedCenterRadius)
                put("decayedTiles", JSONArray().apply {
                    slot.decayedTileCoords.forEach { c -> put(JSONArray().put(c.x).put(c.y)) }
                })
                put("bag", JSONArray().apply { slot.tileBag.forEach { put(encodeTileImpl(it)) } })
                put("board", encodeBoardImpl(slot.board))
                put("history", JSONArray().apply { slot.turnHistory.forEach { put(encodeTurnRecordImpl(it)) } })
            })
        }

        private fun decodeSessionImpl(o: JSONObject): GrowingBoardSession? {
            val mode = runCatching { GrowingBoardMode.valueOf(o.getString("mode")) }.getOrNull() ?: return null
            val rObj = o.getJSONObject("ruleset")
            val langs = buildList {
                val a = rObj.optJSONArray("langs")
                if (a != null) for (i in 0 until a.length()) add(a.getString(i))
            }.ifEmpty { listOf("en") }
            val lexIds = rObj.optJSONArray("lexIds")
            val lexLangs = rObj.optJSONArray("lexLangs")
            val lexNames = rObj.optJSONArray("lexNames")
            val lexShas = rObj.optJSONArray("lexShas")
            val lexRefs = buildList {
                if (lexIds != null) {
                    for (i in 0 until lexIds.length()) {
                        add(
                            LexiconRef(
                                id = lexIds.getString(i),
                                languageCode = lexLangs?.optString(i, "en") ?: "en",
                                displayName = lexNames?.optString(i, "English") ?: "English",
                                sha256 = lexShas?.optString(i, "")?.take(128) ?: ""
                            )
                        )
                    }
                }
            }
            val hardModeDecay = o.optBoolean("hardModeDecay", false)
            val parsedDecayStyle = o.optString("decayStyle", "").takeIf { it.isNotBlank() }?.let { raw ->
                runCatching { GrowingBoardEngine.DecayStyle.valueOf(raw) }.getOrNull()
            }
            val resolvedDecayStyle = GrowingBoardEngine.resolveDecayStyle(hardModeDecay, parsedDecayStyle)
            val effectiveHardMode = resolvedDecayStyle != GrowingBoardEngine.DecayStyle.NONE
            val baseRuleset = GrowingBoardEngine.buildBalancedRuleset(
                mode = mode,
                hardModeDecay = effectiveHardMode,
                languageCodes = langs,
                lexiconRefs = lexRefs.ifEmpty { Ruleset.classic().lexiconRefs },
                splitDigraphsInMixedLanguage = rObj.optBoolean("splitDigraphs", true),
                decayStyle = resolvedDecayStyle
            )

            val seats = buildList {
                val sa = o.getJSONArray("seats")
                for (i in 0 until sa.length()) {
                    val so = sa.getJSONObject(i)
                    add(
                        PlayerSeat(
                            seatIndex = so.getInt("idx"),
                            playerId = so.getString("pid"),
                            displayName = so.getString("name"),
                            kind = runCatching { PlayerKind.valueOf(so.getString("kind")) }.getOrDefault(PlayerKind.HUMAN),
                            aiTier = if (so.has("aiTier")) so.getInt("aiTier") else null,
                            aiStyle = runCatching { AiStyle.valueOf(so.optString("aiStyle", "BALANCED")) }
                                .getOrDefault(AiStyle.BALANCED)
                        )
                    )
                }
            }
            if (seats.isEmpty()) return null

            val scores = LinkedHashMap<Int, Int>()
            val scObj = o.getJSONObject("scores")
            scObj.keys().forEach { k -> scores[k.toInt()] = scObj.getInt(k) }

            val stages = LinkedHashMap<Int, Int>()
            val stObj = o.getJSONObject("playerStages")
            stObj.keys().forEach { k -> stages[k.toInt()] = stObj.getInt(k) }

            val racks = LinkedHashMap<Int, List<Tile>>()
            val rkObj = o.getJSONObject("racks")
            rkObj.keys().forEach { k ->
                val arr = rkObj.getJSONArray(k)
                racks[k.toInt()] = (0 until arr.length()).map { decodeTileImpl(arr.getJSONObject(it)) }
            }

            val slObj = o.getJSONObject("slot")
            val bagArr = slObj.getJSONArray("bag")
            val bag = (0 until bagArr.length()).map { decodeTileImpl(bagArr.getJSONObject(it)) }
            val board = decodeBoardImpl(slObj.getJSONObject("board"))
            val histArr = slObj.optJSONArray("history") ?: JSONArray()
            val history = (0 until histArr.length()).mapNotNull { decodeTurnRecordImpl(histArr.getJSONObject(it)) }

            val decayedTilesArr = slObj.optJSONArray("decayedTiles") ?: JSONArray()
            val decayedTiles = LinkedHashSet<Coord>(decayedTilesArr.length())
            for (i in 0 until decayedTilesArr.length()) {
                val pair = decayedTilesArr.optJSONArray(i) ?: continue
                if (pair.length() >= 2) {
                    decayedTiles += Coord(pair.getInt(0), pair.getInt(1))
                }
            }

            val seatSwapsMap = LinkedHashMap<Int, Int>()
            slObj.optJSONObject("seatConsecSwaps")?.let { sso ->
                sso.keys().forEach { k ->
                    k.toIntOrNull()?.let { seatIdx -> seatSwapsMap[seatIdx] = sso.optInt(k, 0).coerceAtLeast(0) }
                }
            }

            val decayedCenterRadius = slObj.optInt("decayedCenterRadius", 0).coerceAtLeast(0)
            val boardObj = slObj.getJSONObject("board")
            val effectiveBoard = if (!boardObj.has("startZone") && decayedCenterRadius > 0) {
                board.copy(startZone = GrowingBoardEngine.chaseStartZone(board.width, decayedCenterRadius))
            } else {
                board
            }

            val slot = BoardSlotState(
                board = effectiveBoard,
                stageIndex = slObj.getInt("stageIndex"),
                tileBag = bag,
                nextTileId = slObj.getInt("nextTileId"),
                turnHistory = history,
                consecutiveSwaps = slObj.optInt("consecSwaps", 0),
                seatConsecutiveSwaps = seatSwapsMap,
                isFinished = slObj.optBoolean("isFinished", false),
                decayedRingInset = slObj.optInt("decayedInset", 0).coerceAtLeast(0),
                decayedCenterRadius = decayedCenterRadius,
                decayedTileCoords = decayedTiles
            )

            val seatDecaySecMap = LinkedHashMap<Int, Int>()
            o.optJSONObject("seatDecaySec")?.let { obj ->
                obj.keys().forEach { k -> k.toIntOrNull()?.let { idx -> seatDecaySecMap[idx] = obj.optInt(k, 0).coerceAtLeast(0) } }
            }
            val seatDecayGraceMap = LinkedHashMap<Int, Int>()
            o.optJSONObject("seatDecayGraceSec")?.let { obj ->
                obj.keys().forEach { k -> k.toIntOrNull()?.let { idx -> seatDecayGraceMap[idx] = obj.optInt(k, 0).coerceAtLeast(0) } }
            }
            val seatDecayLostMap = LinkedHashMap<Int, Int>()
            o.optJSONObject("seatDecayLost")?.let { obj ->
                obj.keys().forEach { k -> k.toIntOrNull()?.let { idx -> seatDecayLostMap[idx] = obj.optInt(k, 0).coerceAtLeast(0) } }
            }
            val seatCenterRadiusMap = LinkedHashMap<Int, Int>()
            o.optJSONObject("seatCenterRadius")?.let { obj ->
                obj.keys().forEach { k -> k.toIntOrNull()?.let { idx -> seatCenterRadiusMap[idx] = obj.optInt(k, 0).coerceAtLeast(0) } }
            }
            val endgamePenaltiesMap = LinkedHashMap<Int, Int>()
            o.optJSONObject("endgamePenalties")?.let { obj ->
                obj.keys().forEach { k -> k.toIntOrNull()?.let { idx -> endgamePenaltiesMap[idx] = obj.optInt(k, 0).coerceAtLeast(0) } }
            }
            val sharedDecaySec = o.optInt("decaySec", 0)
            val resolvedSeatDecay = if (effectiveHardMode && seatDecaySecMap.isEmpty()) {
                seats.associate { it.seatIndex to sharedDecaySec }
            } else {
                seatDecaySecMap
            }
            val resolvedSeatGrace = if (effectiveHardMode && seatDecayGraceMap.isEmpty()) {
                seats.associate { it.seatIndex to o.optInt("decayGraceSec", 0).coerceAtLeast(0) }
            } else {
                seatDecayGraceMap
            }
            val langScale = o.optDouble("langScale", 1.0)
                .takeIf { it.isFinite() && it > 0.0 }
                ?.coerceIn(GrowingBoardEngine.LANGUAGE_SCALE_MIN, GrowingBoardEngine.LANGUAGE_SCALE_MAX)
                ?: 1.0

            val activeSeat = o.getInt("activeSeat")
            // A save whose active seat isn't one of its seats can't be resumed.
            if (seats.none { it.seatIndex == activeSeat }) return null
            return GrowingBoardSession(
                sessionId = o.getString("sessionId"),
                mode = mode,
                ruleset = baseRuleset.copy(boardWidth = effectiveBoard.width, boardHeight = effectiveBoard.height),
                seats = seats,
                showAllRacks = o.optBoolean("showAllRacks", false),
                racks = racks,
                scores = scores,
                activeSeatIndex = activeSeat,
                turnNumber = o.getInt("turnNumber"),
                slots = mapOf(GrowingBoardEngine.SHARED_SLOT_KEY to slot),
                playerStages = stages,
                lastExpansionEvent = null,
                activePlayerHasWordPlay = o.optBoolean("activeHasPlay", true),
                isFinished = o.optBoolean("isFinished", false),
                hardModeDecay = effectiveHardMode,
                decayStyle = resolvedDecayStyle,
                decaySecondsRemaining = sharedDecaySec,
                decayGraceSecondsRemaining = o.optInt("decayGraceSec", 0).coerceAtLeast(0),
                seatDecaySeconds = resolvedSeatDecay,
                seatDecayGraceSeconds = resolvedSeatGrace,
                seatDecayRingsLost = seatDecayLostMap,
                seatCenterDecayRadius = seatCenterRadiusMap,
                decayRingsLost = o.optInt("decayLost", 0),
                voidedTilesCount = o.optInt("voidedTiles", 0),
                lastDecayEvent = null,
                peakBoardSize = o.optInt("peakSize", effectiveBoard.width),
                languageThresholdScale = langScale,
                endgameRackPenalties = endgamePenaltiesMap
            )
        }

        private fun encodeTileImpl(t: Tile): JSONObject = JSONObject().apply {
            put("id", t.id)
            put("s", t.symbol)
            put("p", t.points)
            if (t.isBlank) put("b", true)
            t.assignedBlankSymbol?.let { put("a", it) }
        }

        private fun decodeTileImpl(o: JSONObject): Tile = Tile(
            id = o.getInt("id"),
            symbol = o.getString("s"),
            points = o.getInt("p"),
            isBlank = o.optBoolean("b", false),
            assignedBlankSymbol = o.optString("a", "").takeIf { it.isNotEmpty() }
        )

        private fun encodeBoardImpl(b: Board): JSONObject = JSONObject().apply {
            put("w", b.width)
            put("h", b.height)
            put("startZone", JSONObject().apply {
                put("xMin", b.startZone.xRange.first)
                put("xMax", b.startZone.xRange.last)
                put("yMin", b.startZone.yRange.first)
                put("yMax", b.startZone.yRange.last)
                if (b.startZone.excluded.isNotEmpty()) {
                    put("excluded", JSONArray().apply {
                        b.startZone.excluded.forEach { c -> put(JSONArray().put(c.x).put(c.y)) }
                    })
                }
            })
            put("bonuses", JSONArray().apply {
                b.bonusSquares.forEach { (c, type) ->
                    if (type != BonusSquareType.NONE) {
                        put(JSONObject().apply {
                            put("x", c.x); put("y", c.y); put("t", type.name)
                        })
                    }
                }
            })
            put("tiles", JSONArray().apply {
                b.placedTiles.forEach { (c, pt) ->
                    put(JSONObject().apply {
                        put("x", c.x); put("y", c.y)
                        put("turn", pt.placedOnTurn)
                        put("tile", encodeTileImpl(pt.tile))
                    })
                }
            })
        }

        private fun decodeBoardImpl(o: JSONObject): Board {
            val w = o.getInt("w")
            val h = o.getInt("h")
            val bonuses = LinkedHashMap<Coord, BonusSquareType>()
            val ba = o.optJSONArray("bonuses") ?: JSONArray()
            for (i in 0 until ba.length()) {
                val bo = ba.getJSONObject(i)
                val t = runCatching { BonusSquareType.valueOf(bo.getString("t")) }.getOrDefault(BonusSquareType.NONE)
                bonuses[Coord(bo.getInt("x"), bo.getInt("y"))] = t
            }
            val placed = LinkedHashMap<Coord, PlacedTile>()
            val ta = o.optJSONArray("tiles") ?: JSONArray()
            for (i in 0 until ta.length()) {
                val to = ta.getJSONObject(i)
                val c = Coord(to.getInt("x"), to.getInt("y"))
                placed[c] = PlacedTile(c, decodeTileImpl(to.getJSONObject("tile")), to.getInt("turn"))
            }
            val startZone = o.optJSONObject("startZone")?.let { sz ->
                val xMin = sz.optInt("xMin", w / 2).coerceIn(0, (w - 1).coerceAtLeast(0))
                val xMax = sz.optInt("xMax", xMin).coerceIn(xMin, (w - 1).coerceAtLeast(0))
                val yMin = sz.optInt("yMin", h / 2).coerceIn(0, (h - 1).coerceAtLeast(0))
                val yMax = sz.optInt("yMax", yMin).coerceIn(yMin, (h - 1).coerceAtLeast(0))
                val excluded = LinkedHashSet<Coord>()
                sz.optJSONArray("excluded")?.let { exArr ->
                    for (i in 0 until exArr.length()) {
                        val pair = exArr.optJSONArray(i) ?: continue
                        if (pair.length() >= 2) {
                            excluded += Coord(pair.getInt(0), pair.getInt(1))
                        }
                    }
                }
                StartZone(xMin..xMax, yMin..yMax, excluded)
            } ?: StartZone.forDimensions(w, h)
            return Board(
                width = w,
                height = h,
                topology = BoardTopology(),
                startZone = startZone,
                bonusSquares = bonuses,
                placedTiles = placed
            )
        }

        private fun encodeTurnRecordImpl(r: TurnRecord): JSONObject = JSONObject().apply {
            put("t", r.turnNumber)
            put("s", r.seatIndex)
            put("p", r.playerId)
            put("d", r.scoreDelta)
            put("ts", r.timestampEpochMs)
            when (val a = r.action) {
                is TurnAction.PlayWords -> {
                    put("k", "PLAY")
                    put("pl", JSONArray().apply {
                        a.placements.forEach { p ->
                            put(JSONObject().apply {
                                put("x", p.coord.x); put("y", p.coord.y); put("id", p.tileId)
                                p.assignedBlankSymbol?.let { put("b", it) }
                            })
                        }
                    })
                }
                is TurnAction.TileSwap -> {
                    put("k", "SWAP")
                    put("ids", JSONArray(a.tileIds))
                }
                is TurnAction.Pass -> put("k", "PASS")
                is TurnAction.Resign -> put("k", "RESIGN")
            }
            put("w", JSONArray().apply {
                r.formedWords.forEach { fw ->
                    put(JSONObject().apply {
                        put("word", fw.word)
                        put("score", fw.score)
                        put("coords", JSONArray().apply {
                            fw.coords.forEach { c -> put(JSONArray().put(c.x).put(c.y)) }
                        })
                        if (fw.tileSnapshots.isNotEmpty()) {
                            put("tiles", JSONArray().apply {
                                fw.tileSnapshots.forEach { ts ->
                                    put(JSONObject().apply {
                                        put("x", ts.coord.x); put("y", ts.coord.y)
                                        put("id", ts.tileId); put("s", ts.symbol); put("p", ts.points)
                                        if (ts.isBlank) put("b", true)
                                        ts.bonusApplied?.let { put("bn", it.name) }
                                    })
                                }
                            })
                        }
                        if (fw.isReversed) put("rev", true)
                    })
                }
            })
        }

        private fun decodeTurnRecordImpl(o: JSONObject): TurnRecord? {
            val action: TurnAction = when (o.optString("k", "PASS")) {
                "PLAY" -> {
                    val arr = o.optJSONArray("pl") ?: JSONArray()
                    val pl = (0 until arr.length()).map { i ->
                        val po = arr.getJSONObject(i)
                        TilePlacementInput(
                            coord = Coord(po.getInt("x"), po.getInt("y")),
                            tileId = po.getInt("id"),
                            assignedBlankSymbol = po.optString("b", "").takeIf { it.isNotEmpty() }
                        )
                    }
                    TurnAction.PlayWords(pl)
                }
                "SWAP" -> {
                    val arr = o.optJSONArray("ids") ?: JSONArray()
                    TurnAction.TileSwap((0 until arr.length()).map { arr.getInt(it) })
                }
                "RESIGN" -> TurnAction.Resign
                else -> TurnAction.Pass
            }
            val wordsArr = o.optJSONArray("w") ?: JSONArray()
            val words = (0 until wordsArr.length()).map { i ->
                val wo = wordsArr.getJSONObject(i)
                val ca = wo.optJSONArray("coords") ?: JSONArray()
                val coords = (0 until ca.length()).map { j ->
                    val pair = ca.getJSONArray(j)
                    Coord(pair.getInt(0), pair.getInt(1))
                }
                val tileSnaps = buildList {
                    wo.optJSONArray("tiles")?.let { ta ->
                        for (j in 0 until ta.length()) {
                            val to = ta.getJSONObject(j)
                            add(
                                FormedWordTile(
                                    coord = Coord(to.getInt("x"), to.getInt("y")),
                                    tileId = to.optInt("id", -1),
                                    symbol = to.optString("s", ""),
                                    points = to.optInt("p", 0),
                                    isBlank = to.optBoolean("b", false),
                                    bonusApplied = to.optString("bn", "").takeIf { it.isNotEmpty() }
                                        ?.let { runCatching { BonusSquareType.valueOf(it) }.getOrNull() }
                                )
                            )
                        }
                    }
                }
                val axis = if (coords.size >= 2 && coords[0].x == coords[1].x) Axis.VERTICAL else Axis.HORIZONTAL
                FormedWord(
                    word = wo.getString("word"),
                    coords = coords,
                    axis = axis,
                    score = wo.getInt("score"),
                    isReversed = wo.optBoolean("rev", false),
                    tileSnapshots = tileSnaps
                )
            }
            return TurnRecord(
                turnNumber = o.getInt("t"),
                seatIndex = o.getInt("s"),
                playerId = o.getString("p"),
                action = action,
                formedWords = words,
                scoreDelta = o.getInt("d"),
                timestampEpochMs = o.optLong("ts", 0L)
            )
        }
    }

    private val slotsDir = File(rootDir, "growing_board_slots").apply { mkdirs() }
    private val chaseSlotsDir = File(rootDir, "growing_board_chase_slots").apply { mkdirs() }

    init {
        synchronized(STORAGE_LOCK) { moveChaseSlotsOutOfLegacyFolder() }
    }

    private fun isChaseSlotKey(slotKey: String): Boolean = slotKey.endsWith(CHASE_SLOT_SUFFIX)

    private fun dirForSlot(slotKey: String): File = if (isChaseSlotKey(slotKey)) chaseSlotsDir else slotsDir

    /**
     * Moves Chase saves written by earlier builds (or by one of them after a rollback) into
     * [chaseSlotsDir], where older app versions can't find them.
     */
    private fun moveChaseSlotsOutOfLegacyFolder() {
        val stray = slotsDir.listFiles { f ->
            f.isFile && f.name.endsWith(".json") && isChaseSlotKey(f.name.removeSuffix(".json"))
        } ?: return
        for (file in stray) migrateChaseSlot(file.name.removeSuffix(".json"))
    }

    private fun legacyChaseFile(slotKey: String): File? =
        if (isChaseSlotKey(slotKey) && SLOT_KEY_REGEX.matches(slotKey)) File(slotsDir, "$slotKey.json") else null

    // A copy that can't be parsed counts as the oldest, so it never wins over a loadable save.
    private fun savedAtOf(file: File): Long =
        runCatching {
            if (!file.isFile || file.length() > MAX_SLOT_FILE_BYTES) return@runCatching Long.MIN_VALUE
            val o = JSONObject(file.readText())
            // Rank only copies loadSession could open; anything else is the oldest.
            if (decodeSessionJson(o) == null) Long.MIN_VALUE else o.optLong("savedAt", file.lastModified())
        }.getOrDefault(Long.MIN_VALUE)

    /**
     * Moves one Chase save out of the legacy folder. When both folders hold the slot (a rolled-back
     * build kept playing it), the copy saved most recently wins. Returns true when no legacy copy
     * remains, so callers can tell a failed move from a finished one.
     */
    private fun migrateChaseSlot(slotKey: String): Boolean {
        val legacy = legacyChaseFile(slotKey) ?: return true
        if (!legacy.exists()) return true
        val target = File(chaseSlotsDir, legacy.name)
        try {
            if (target.exists() && savedAtOf(target) >= savedAtOf(legacy)) {
                legacy.delete()
            } else {
                java.nio.file.Files.move(
                    legacy.toPath(),
                    target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE
                )
                restrictToOwner(target)
            }
        } catch (e: Exception) {
            android.util.Log.w("GrowingBoardStorage", "Could not move Chase save ${legacy.name}", e)
        }
        return !legacy.exists()
    }

    /**
     * The copy of [slotKey] that Resume should open: the newest by `savedAt`, the same one the saved-game
     * list shows. A legacy Chase copy only wins when it is newer, so a failed cleanup of an older one
     * can't resume stale progress.
     */
    private fun newestSlotFile(slotKey: String): File? {
        val file = safeSlotFile(slotKey) ?: return null
        val legacy = legacyChaseFile(slotKey)?.takeIf { it.isFile } ?: return file
        if (!file.isFile) return legacy
        return if (savedAtOf(file) >= savedAtOf(legacy)) file else legacy
    }

    private fun safeSlotFile(slotKey: String, suffix: String = ".json"): File? {
        if (!SLOT_KEY_REGEX.matches(slotKey)) return null
        val canonicalRoot = dirForSlot(slotKey).canonicalFile
        val candidate = File(canonicalRoot, "$slotKey$suffix").canonicalFile
        return if (candidate.path.startsWith(canonicalRoot.path + File.separator)) candidate else null
    }

    private fun restrictToOwner(file: File) {
        try {
            file.setReadable(false, false)
            file.setReadable(true, true)
            file.setWritable(false, false)
            file.setWritable(true, true)
        } catch (_: Throwable) {}
    }

    /** Saves [session] to its slot; false when the write failed and the previous save was kept. */
    fun saveSession(session: GrowingBoardSession): Boolean = synchronized(STORAGE_LOCK) { saveSessionLocked(session) }

    private fun saveSessionLocked(session: GrowingBoardSession): Boolean {
        if (session.isFinished) {
            return deleteSlot(session.slotKey)
        }
        // If a newer Chase copy is stuck in the legacy folder, writing here would hide it behind an
        // older game. A stale legacy copy that only failed to delete doesn't block saving: this write
        // stays the newest, so Resume and the saved-game list keep agreeing.
        if (!migrateChaseSlot(session.slotKey) && newestSlotFile(session.slotKey) == legacyChaseFile(session.slotKey)) {
            return false
        }
        val file = safeSlotFile(session.slotKey) ?: return false
        val tmp = safeSlotFile(session.slotKey, ".json.tmp") ?: return false
        // Stay ahead of a stale legacy copy that couldn't be deleted, even if the clock moved back, so
        // this save remains the one Resume opens.
        val staleLegacySavedAt = legacyChaseFile(session.slotKey)?.takeIf { it.isFile }?.let { savedAtOf(it) }
        val savedAt = maxOf(System.currentTimeMillis(), (staleLegacySavedAt ?: Long.MIN_VALUE) + 1)
        val bytes = encodeSessionJson(session, savedAt).toString().toByteArray(Charsets.UTF_8)
        // loadSession refuses files over this size, so writing one would replace a loadable save with one
        // that can't be resumed.
        if (bytes.size > MAX_SLOT_FILE_BYTES) {
            android.util.Log.w("GrowingBoardStorage", "Save slot ${session.slotKey} is too large (${bytes.size} bytes)")
            return false
        }
        try {
            tmp.writeBytes(bytes)
        } catch (e: java.io.IOException) {
            tmp.delete()
            android.util.Log.w("GrowingBoardStorage", "Could not write save slot ${session.slotKey}", e)
            return false
        }
        restrictToOwner(tmp)
        // Replace the slot in one step. If the move fails, keep the previous save intact rather than
        // rewriting the live file in place, where a crash mid-write would corrupt it.
        try {
            java.nio.file.Files.move(
                tmp.toPath(),
                file.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE
            )
            restrictToOwner(file)
            return true
        } catch (e: Exception) {
            tmp.delete()
            android.util.Log.w("GrowingBoardStorage", "Could not replace save slot ${session.slotKey}", e)
            return false
        }
    }

    /** Deletes a slot; true when it is gone afterwards (an absent slot counts as deleted). */
    fun deleteSlot(slotKey: String): Boolean = synchronized(STORAGE_LOCK) { deleteSlotLocked(slotKey) }

    private fun deleteSlotLocked(slotKey: String): Boolean {
        val file = safeSlotFile(slotKey) ?: return true
        // With two copies, delete the older one first and stop if that fails, so a failed delete leaves
        // the newest checkpoint in place instead of promoting an older one.
        val copies = listOfNotNull(file, legacyChaseFile(slotKey)).filter { it.exists() }
        val newest = newestSlotFile(slotKey)
        for (copy in copies.sortedBy { it == newest }) {
            if (!copy.delete() && copy.exists()) return false
        }
        return copies.none { it.exists() }
    }

    /** Deletes every slot; true only when none remain. */
    fun clearAllSlots(): Boolean = synchronized(STORAGE_LOCK) { clearAllSlotsLocked() }

    private fun clearAllSlotsLocked(): Boolean {
        // Chase slots go through deleteSlot, which deletes the older copy first and stops if that fails,
        // so a partial clear can't leave an older checkpoint as the only one. Everything else is deleted.
        val chaseKeys = (slotsDir.listFiles().orEmpty().toList() + chaseSlotsDir.listFiles().orEmpty().toList())
            .map { it.name }
            .filter { it.endsWith(".json") && isChaseSlotKey(it.removeSuffix(".json")) }
            .map { it.removeSuffix(".json") }
            .toSet()
        chaseKeys.forEach { deleteSlot(it) }
        slotsDir.listFiles()?.forEach { f ->
            if (f.name.removeSuffix(".json") !in chaseKeys) f.delete()
        }
        chaseSlotsDir.listFiles()?.forEach { f ->
            if (f.name.removeSuffix(".json") !in chaseKeys) f.delete()
        }
        return slotsDir.listFiles().isNullOrEmpty() && chaseSlotsDir.listFiles().isNullOrEmpty()
    }

    fun loadSession(slotKey: String): GrowingBoardSession? = synchronized(STORAGE_LOCK) { loadSessionLocked(slotKey) }

    private fun loadSessionLocked(slotKey: String): GrowingBoardSession? {
        // If a Chase save couldn't be moved yet, read whichever copy is newest rather than lose it.
        migrateChaseSlot(slotKey)
        val file = newestSlotFile(slotKey) ?: return null
        if (!file.exists() || !file.isFile || file.length() > MAX_SLOT_FILE_BYTES) return null
        return runCatching {
            decodeSessionJson(JSONObject(file.readText()))
        }.getOrNull()
    }

    fun listSavedSummaries(): List<SavedGrowingBoardSummary> = synchronized(STORAGE_LOCK) { listSavedSummariesLocked() }

    private fun listSavedSummariesLocked(): List<SavedGrowingBoardSummary> {
        moveChaseSlotsOutOfLegacyFolder()
        val accept = java.io.FileFilter { f ->
            f.isFile && f.name.endsWith(".json") && f.length() <= MAX_SLOT_FILE_BYTES
        }
        // Chase folder first, so on a savedAt tie the stable sort below shows the copy Resume opens.
        val files: List<File> = chaseSlotsDir.listFiles(accept).orEmpty().toList() + slotsDir.listFiles(accept).orEmpty().toList()
        if (files.isEmpty()) return emptyList()
        return files.mapNotNull { file ->
            runCatching {
                val o = JSONObject(file.readText())
                val session = decodeSessionJson(o) ?: return@mapNotNull null
                if (session.isFinished) return@mapNotNull null
                val score = when (session.mode) {
                    GrowingBoardMode.COOPERATIVE -> session.teamScore()
                    else -> session.scores.values.maxOrNull() ?: 0
                }
                SavedGrowingBoardSummary(
                    slotKey = session.slotKey,
                    sessionId = session.sessionId,
                    mode = session.mode,
                    hardModeDecay = session.hardModeDecay,
                    decayStyle = session.effectiveDecayStyle,
                    boardSize = session.sharedSlot().activePlayableSize.coerceAtLeast(1),
                    turnNumber = session.turnNumber,
                    scoreSummary = score,
                    decaySecondsRemaining = session.decaySecondsRemaining,
                    savedEpochMs = o.optLong("savedAt", file.lastModified()),
                    seatNames = session.seats.map { it.displayName }
                )
            }.getOrNull()
        }.sortedByDescending { it.savedEpochMs }
            // A Chase slot that couldn't be moved can exist in both folders; list it once.
            .distinctBy { it.slotKey }
    }
}
