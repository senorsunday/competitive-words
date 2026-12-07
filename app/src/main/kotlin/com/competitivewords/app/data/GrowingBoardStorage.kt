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
 * Each (mode, hardModeDecay) combination saves to its own atomic JSON file under
 * `growing_board_slots/<slotKey>.json`, allowing players to leave one Growing Board game paused
 * while starting and playing a different Growing Board mode or difficulty.
 */
class GrowingBoardStorage(rootDir: File) {

    private val slotsDir = File(rootDir, "growing_board_slots").apply { mkdirs() }

    fun saveSession(session: GrowingBoardSession) {
        if (session.isFinished) {
            deleteSlot(session.slotKey)
            return
        }
        val file = File(slotsDir, "${session.slotKey}.json")
        val json = encodeSession(session, System.currentTimeMillis())
        val tmp = File(slotsDir, "${session.slotKey}.json.tmp")
        tmp.writeText(json.toString())
        if (!tmp.renameTo(file)) {
            file.writeText(json.toString())
            tmp.delete()
        }
    }

    fun deleteSlot(slotKey: String) {
        File(slotsDir, "$slotKey.json").delete()
    }

    fun clearAllSlots() {
        slotsDir.listFiles()?.forEach { it.delete() }
    }

    fun loadSession(slotKey: String): GrowingBoardSession? {
        val file = File(slotsDir, "$slotKey.json")
        if (!file.exists()) return null
        return runCatching {
            decodeSession(JSONObject(file.readText()))
        }.getOrNull()
    }

    fun listSavedSummaries(): List<SavedGrowingBoardSummary> {
        val files = slotsDir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return emptyList()
        return files.mapNotNull { file ->
            runCatching {
                val o = JSONObject(file.readText())
                val session = decodeSession(o) ?: return@mapNotNull null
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
                    boardSize = session.sharedSlot().board.width,
                    turnNumber = session.turnNumber,
                    scoreSummary = score,
                    decaySecondsRemaining = session.decaySecondsRemaining,
                    savedEpochMs = o.optLong("savedAt", file.lastModified()),
                    seatNames = session.seats.map { it.displayName }
                )
            }.getOrNull()
        }.sortedByDescending { it.savedEpochMs }
    }

    private fun encodeSession(s: GrowingBoardSession, savedAt: Long): JSONObject = JSONObject().apply {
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
        put("decaySec", s.decaySecondsRemaining)
        put("decayLost", s.decayRingsLost)
        put("voidedTiles", s.voidedTilesCount)
        put("peakSize", s.peakBoardSize)

        // Ruleset essentials
        put("ruleset", JSONObject().apply {
            put("id", s.ruleset.id)
            put("name", s.ruleset.name)
            put("rackSize", s.ruleset.rackSize)
            put("fullRackBonus", s.ruleset.fullRackBonus)
            put("langs", JSONArray(s.ruleset.languageCodes))
            put("lexIds", JSONArray(s.ruleset.lexiconRefs.map { it.id }))
            put("lexLangs", JSONArray(s.ruleset.lexiconRefs.map { it.languageCode }))
            put("lexNames", JSONArray(s.ruleset.lexiconRefs.map { it.displayName }))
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
                put(k.toString(), JSONArray().apply { tiles.forEach { put(encodeTile(it)) } })
            }
        })

        // Shared board slot
        val slot = s.sharedSlot()
        put("slot", JSONObject().apply {
            put("stageIndex", slot.stageIndex)
            put("nextTileId", slot.nextTileId)
            put("consecSwaps", slot.consecutiveSwaps)
            put("isFinished", slot.isFinished)
            put("bag", JSONArray().apply { slot.tileBag.forEach { put(encodeTile(it)) } })
            put("board", encodeBoard(slot.board))
            put("history", JSONArray().apply { slot.turnHistory.forEach { put(encodeTurnRecord(it)) } })
        })
    }

    private fun decodeSession(o: JSONObject): GrowingBoardSession? {
        val mode = runCatching { GrowingBoardMode.valueOf(o.getString("mode")) }.getOrNull() ?: return null
        val rObj = o.getJSONObject("ruleset")
        val langs = buildList {
            val a = rObj.optJSONArray("langs")
            if (a != null) for (i in 0 until a.length()) add(a.getString(i))
        }.ifEmpty { listOf("en") }
        val lexIds = rObj.optJSONArray("lexIds")
        val lexLangs = rObj.optJSONArray("lexLangs")
        val lexNames = rObj.optJSONArray("lexNames")
        val lexRefs = buildList {
            if (lexIds != null) {
                for (i in 0 until lexIds.length()) {
                    add(
                        LexiconRef(
                            id = lexIds.getString(i),
                            languageCode = lexLangs?.optString(i, "en") ?: "en",
                            displayName = lexNames?.optString(i, "English") ?: "English",
                            sha256 = ""
                        )
                    )
                }
            }
        }
        val baseRuleset = Ruleset.classic().copy(
            id = rObj.optString("id", "growing_board"),
            name = rObj.optString("name", "Growing Board"),
            rackSize = rObj.optInt("rackSize", 7),
            fullRackBonus = rObj.optInt("fullRackBonus", 50),
            languageCodes = langs,
            lexiconRefs = lexRefs.ifEmpty { Ruleset.classic().lexiconRefs },
            splitDigraphsInMixedLanguage = rObj.optBoolean("splitDigraphs", true),
            autoScaleTileBag = false,
            minBagSizeForSwap = 1,
            allowStealBlank = false,
            matchClock = MatchClockConfig(mode = MatchClockMode.NONE)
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
            racks[k.toInt()] = (0 until arr.length()).map { decodeTile(arr.getJSONObject(it)) }
        }

        val slObj = o.getJSONObject("slot")
        val bagArr = slObj.getJSONArray("bag")
        val bag = (0 until bagArr.length()).map { decodeTile(bagArr.getJSONObject(it)) }
        val board = decodeBoard(slObj.getJSONObject("board"))
        val histArr = slObj.optJSONArray("history") ?: JSONArray()
        val history = (0 until histArr.length()).mapNotNull { decodeTurnRecord(histArr.getJSONObject(it)) }

        val slot = BoardSlotState(
            board = board,
            stageIndex = slObj.getInt("stageIndex"),
            tileBag = bag,
            nextTileId = slObj.getInt("nextTileId"),
            turnHistory = history,
            consecutiveSwaps = slObj.optInt("consecSwaps", 0),
            isFinished = slObj.optBoolean("isFinished", false)
        )

        return GrowingBoardSession(
            sessionId = o.getString("sessionId"),
            mode = mode,
            ruleset = baseRuleset.copy(boardWidth = board.width, boardHeight = board.height),
            seats = seats,
            showAllRacks = o.optBoolean("showAllRacks", false),
            racks = racks,
            scores = scores,
            activeSeatIndex = o.getInt("activeSeat"),
            turnNumber = o.getInt("turnNumber"),
            slots = mapOf(GrowingBoardEngine.SHARED_SLOT_KEY to slot),
            playerStages = stages,
            lastExpansionEvent = null,
            activePlayerHasWordPlay = o.optBoolean("activeHasPlay", true),
            isFinished = o.optBoolean("isFinished", false),
            hardModeDecay = o.optBoolean("hardModeDecay", false),
            decaySecondsRemaining = o.optInt("decaySec", 0),
            decayRingsLost = o.optInt("decayLost", 0),
            voidedTilesCount = o.optInt("voidedTiles", 0),
            lastDecayEvent = null,
            peakBoardSize = o.optInt("peakSize", board.width)
        )
    }

    private fun encodeTile(t: Tile): JSONObject = JSONObject().apply {
        put("id", t.id)
        put("s", t.symbol)
        put("p", t.points)
        if (t.isBlank) put("b", true)
        t.assignedBlankSymbol?.let { put("a", it) }
    }

    private fun decodeTile(o: JSONObject): Tile = Tile(
        id = o.getInt("id"),
        symbol = o.getString("s"),
        points = o.getInt("p"),
        isBlank = o.optBoolean("b", false),
        assignedBlankSymbol = o.optString("a", "").takeIf { it.isNotEmpty() }
    )

    private fun encodeBoard(b: Board): JSONObject = JSONObject().apply {
        put("w", b.width)
        put("h", b.height)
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
                    put("tile", encodeTile(pt.tile))
                })
            }
        })
    }

    private fun decodeBoard(o: JSONObject): Board {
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
            placed[c] = PlacedTile(c, decodeTile(to.getJSONObject("tile")), to.getInt("turn"))
        }
        return Board(
            width = w,
            height = h,
            topology = BoardTopology(),
            startZone = StartZone.forDimensions(w, h),
            bonusSquares = bonuses,
            placedTiles = placed
        )
    }

    private fun encodeTurnRecord(r: TurnRecord): JSONObject = JSONObject().apply {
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
                    if (fw.isReversed) put("rev", true)
                })
            }
        })
    }

    private fun decodeTurnRecord(o: JSONObject): TurnRecord? {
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
            val axis = if (coords.size >= 2 && coords[0].x == coords[1].x) Axis.VERTICAL else Axis.HORIZONTAL
            FormedWord(
                word = wo.getString("word"),
                coords = coords,
                axis = axis,
                score = wo.getInt("score"),
                isReversed = wo.optBoolean("rev", false)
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
