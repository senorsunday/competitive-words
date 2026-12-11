package com.competitivewords.app.firebase

import com.competitivewords.app.network.WireCodec
import com.competitivewords.core.engine.ItemInstance
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.ItemModeEngine.ItemEvent
import com.competitivewords.core.engine.ItemModeEngine.ItemModeSession
import com.competitivewords.core.engine.ItemModeEngine.PeekEffect
import com.competitivewords.core.engine.ItemType
import com.competitivewords.core.engine.ScoreBreakdownEntry
import com.competitivewords.core.engine.ScoreEntryKind
import com.competitivewords.core.engine.ScorePart
import com.competitivewords.core.model.*
import com.competitivewords.core.util.CompactCompression
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Full-fidelity JSON & compact compressed turn-code (`CWIM1:`) serializer/deserializer for
 * **Item Mode** multiplayer across ALL transports:
 * - **Firebase Cloud** (`/rooms/{roomId}/snapshots/latest`)
 * - **LAN Wi-Fi / Nearby Offline / USB Direct / Internet WebRTC** (`PeerMessage.TurnStateSync`)
 * - **SMS / MMS / RCS / UHF Radio / QR Code / NFC / Resume Transfer** (`CWIM1:` & deep link)
 */
object ItemModeSessionCodec {

    const val ITEM_RULESET_PREFIX = "Item · "
    const val TURN_CODE_PREFIX = "CWIM1:"
    const val DEEP_LINK_PREFIX = "competitivewords://itemturn?data="
    private const val FORMAT_MARKER = "cw_item_v1"
    private const val MAX_DECOMPRESSED_BYTES = 256 * 1024

    fun isItemModeRoomRuleset(rulesetName: String): Boolean =
        rulesetName.startsWith(ITEM_RULESET_PREFIX)

    fun tagRoomRulesetName(rulesetName: String): String =
        if (isItemModeRoomRuleset(rulesetName)) rulesetName else "$ITEM_RULESET_PREFIX$rulesetName"

    fun stripRoomRulesetPrefix(rulesetName: String): String =
        if (isItemModeRoomRuleset(rulesetName)) rulesetName.removePrefix(ITEM_RULESET_PREFIX) else rulesetName

    fun isItemModeSnapshot(snapshotJson: String): Boolean {
        val trimmed = snapshotJson.trimStart()
        if (!trimmed.startsWith("{")) return false
        return trimmed.contains("\"$FORMAT_MARKER\"")
    }

    fun isItemTurnCode(raw: String): Boolean {
        val trimmed = raw.trim()
        return trimmed.contains(TURN_CODE_PREFIX) || trimmed.contains(DEEP_LINK_PREFIX)
    }

    fun buildScoresSummary(session: ItemModeSession): String {
        return session.seats.joinToString(" · ") { seat ->
            val sc = session.scores[seat.seatIndex] ?: 0
            "${seat.displayName.take(14)}: $sc"
        }.take(200)
    }

    /** Monotonic sync revision combining turn number and item activation events. */
    fun syncRevision(session: ItemModeSession): Int {
        val maxEv = session.recentEvents.maxOfOrNull { it.sequenceNumber } ?: 0
        return session.turnNumber * 100 + (maxEv % 100) + (if (session.isFinished) 50 else 0)
    }

    fun encode(session: ItemModeSession): String =
        encodeInternal(session, recipientSeatIndex = null)

    /**
     * Encodes an [ItemModeSession] for a specific peer during live P2P sync.
     * While the match is active, opponents' racks are redacted (unless actively peeked with Spyglass),
     * opponents' held item types are hidden, and bag letters are redacted (unless Bag X-Ray is active).
     */
    fun encodeForPeer(session: ItemModeSession, recipientSeatIndex: Int?): String =
        encodeInternal(session, recipientSeatIndex = recipientSeatIndex)

    fun encodeCompactTurnCode(session: ItemModeSession): String {
        val jsonBytes = encode(session).toByteArray(StandardCharsets.UTF_8)
        val compressed = CompactCompression.compressSmallest(jsonBytes)
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(compressed)
        return TURN_CODE_PREFIX + b64
    }

    fun encodeCompactBytes(session: ItemModeSession): ByteArray {
        val jsonBytes = encode(session).toByteArray(StandardCharsets.UTF_8)
        return CompactCompression.compressSmallest(jsonBytes)
    }

    fun formatShareMessage(session: ItemModeSession, turnCode: String): String {
        val lastRec = session.turnHistory.lastOrNull()
        val lastDesc = if (lastRec != null) {
            val actor = session.seats.firstOrNull { it.seatIndex == lastRec.seatIndex }?.displayName ?: "Player"
            when (lastRec.action) {
                is TurnAction.PlayWords -> {
                    val w = lastRec.formedWords.firstOrNull()?.word ?: "word"
                    "$actor played $w (+${lastRec.scoreDelta})"
                }
                is TurnAction.TileSwap -> "$actor swapped tiles"
                TurnAction.Pass -> "$actor passed"
                TurnAction.Resign -> "$actor resigned"
            }
        } else {
            "Item Mode started!"
        }
        val nextName = session.activeSeat().displayName
        val scores = buildScoresSummary(session)
        return "Competitive Words (Item Mode) — $lastDesc | Next: $nextName | $scores\n$DEEP_LINK_PREFIX$turnCode\n$turnCode"
    }

    fun decodeCompactTurnCode(
        raw: String,
        installedLexicons: List<LexiconRef> = emptyList()
    ): ItemModeSession? {
        val extracted = extractTurnCode(raw) ?: return null
        val payloadB64 = extracted.removePrefix(TURN_CODE_PREFIX).trim()
        val compressed = runCatching { Base64.getUrlDecoder().decode(payloadB64) }.getOrNull() ?: return null
        return decodeCompactBytes(compressed, installedLexicons)
    }

    fun decodeCompactBytes(
        compressed: ByteArray,
        installedLexicons: List<LexiconRef> = emptyList()
    ): ItemModeSession? {
        val rawBytes = runCatching {
            CompactCompression.decompress(compressed, maxOutputBytes = MAX_DECOMPRESSED_BYTES)
        }.getOrNull() ?: return null
        val json = String(rawBytes, StandardCharsets.UTF_8)
        return decode(json, installedLexicons)
    }

    private fun extractTurnCode(raw: String): String? {
        val deepIdx = raw.indexOf(DEEP_LINK_PREFIX)
        if (deepIdx >= 0) {
            val after = raw.substring(deepIdx + DEEP_LINK_PREFIX.length)
            val token = after.takeWhile { !it.isWhitespace() && it != '&' }
            if (token.startsWith(TURN_CODE_PREFIX)) return token
        }
        val idx = raw.indexOf(TURN_CODE_PREFIX)
        if (idx >= 0) {
            return raw.substring(idx).takeWhile { !it.isWhitespace() }
        }
        return null
    }

    private fun encodeInternal(session: ItemModeSession, recipientSeatIndex: Int?): String {
        val redactSecrets = recipientSeatIndex != null && !session.isFinished
        val peekedSeat = if (redactSecrets) session.peekEffectsBySeat[recipientSeatIndex]?.targetSeatIndex else null
        val root = JSONObject()
        root.put("fmt", FORMAT_MARKER)
        root.put("sessionId", session.sessionId)
        root.put("ruleset", WireCodec.encodeRuleset(session.ruleset))
        root.put("nextTileId", session.nextTileId)
        root.put("activeSeatIndex", session.activeSeatIndex)
        root.put("turnNumber", session.turnNumber)
        root.put("consecutiveScorelessTurns", session.consecutiveScorelessTurns)
        root.put("isFinished", session.isFinished)
        session.endReason?.let { root.put("endReason", it) }

        // Board
        root.put("board", JSONObject().apply {
            put("w", session.board.width)
            put("h", session.board.height)
            put("sx0", session.board.startZone.xRange.first)
            put("sx1", session.board.startZone.xRange.last)
            put("sy0", session.board.startZone.yRange.first)
            put("sy1", session.board.startZone.yRange.last)
            put("bonuses", JSONArray().apply {
                session.board.bonusSquares.forEach { (c, b) ->
                    if (b != BonusSquareType.NONE) {
                        put(JSONArray().put(c.x).put(c.y).put(b.name))
                    }
                }
            })
            put("placed", JSONArray().apply {
                session.board.placedTiles.values.forEach { pt ->
                    put(JSONObject().apply {
                        put("x", pt.coord.x)
                        put("y", pt.coord.y)
                        put("t", pt.placedOnTurn)
                        put("tile", encodeTile(pt.tile))
                    })
                }
            })
        })

        // Seats
        root.put("seats", JSONArray().apply {
            session.seats.forEach { s ->
                put(JSONObject().apply {
                    put("i", s.seatIndex)
                    put("id", s.playerId)
                    put("n", s.displayName)
                    put("k", s.kind.name)
                    s.aiTier?.let { put("tier", it) }
                    put("style", s.aiStyle.name)
                    s.aiRunnerPeerId?.let { put("runner", it) }
                })
            }
        })

        // Racks
        root.put("racks", JSONObject().apply {
            session.racks.forEach { (seatIdx, tiles) ->
                val arr = JSONArray()
                val visible = !redactSecrets || seatIdx == recipientSeatIndex || seatIdx == peekedSeat
                if (visible) {
                    tiles.forEach { arr.put(encodeTile(it)) }
                } else {
                    tiles.forEachIndexed { idx, _ ->
                        arr.put(encodeTile(Tile(id = -(seatIdx * 100 + idx + 1), symbol = "?", points = 0)))
                    }
                }
                put(seatIdx.toString(), arr)
            }
        })

        // Scores & Endgame penalties
        root.put("scores", JSONObject().apply {
            session.scores.forEach { (s, sc) -> put(s.toString(), sc) }
        })
        if (session.endgameRackPenalties.isNotEmpty()) {
            root.put("penalties", JSONObject().apply {
                session.endgameRackPenalties.forEach { (s, p) -> put(s.toString(), p) }
            })
        }

        // Tile bag
        root.put("bag", JSONArray().apply {
            val redactBag = redactSecrets && !session.isBagRevealed()
            session.tileBag.forEachIndexed { idx, t ->
                if (redactBag) {
                    put(encodeTile(Tile(id = -(10_000 + idx), symbol = "?", points = 0)))
                } else {
                    put(encodeTile(t))
                }
            }
        })

        // Item pool & inventories
        root.put("pool", JSONArray(session.availablePool.map { it.name }))
        root.put("inventories", JSONObject().apply {
            session.inventories.forEach { (seatIdx, items) ->
                val arr = JSONArray()
                items.forEach { inst ->
                    arr.put(JSONObject().apply {
                        put("id", inst.instanceId)
                        put("type", inst.type.name)
                    })
                }
                put(seatIdx.toString(), arr)
            }
        })
        root.put("nextItemInstanceId", session.nextItemInstanceId)
        root.put("itemsUsedThisTurn", session.itemsUsedThisTurn)
        root.put("isOnBonusTurn", session.isOnBonusTurn)
        session.overwriteArmedSeat?.let { root.put("overwriteSeat", it) }
        session.doubleWordArmedSeat?.let { root.put("doubleWordSeat", it) }
        session.cagedWordsArmedSeat?.let { root.put("cagedArmedSeat", it) }
        session.islandAnchorArmedSeat?.let { root.put("islandArmedSeat", it) }
        if (session.wordStealTargetToThief.isNotEmpty()) {
            root.put("wordSteal", JSONObject().apply {
                session.wordStealTargetToThief.forEach { (victim, thief) -> put(victim.toString(), thief) }
            })
        }
        root.put("stacked", encodeCoords(session.stackedCoords))
        root.put("caged", encodeCoords(session.cagedCoords))
        root.put("drops", encodeCoords(session.itemDropCoords))
        if (session.bannedLetterTurnsLeft.isNotEmpty()) {
            root.put("bans", JSONObject().apply {
                session.bannedLetterTurnsLeft.forEach { (sym, turns) -> put(sym, turns) }
            })
        }
        if (session.peekEffectsBySeat.isNotEmpty()) {
            root.put("peeks", JSONObject().apply {
                session.peekEffectsBySeat.forEach { (seatIdx, eff) ->
                    put(seatIdx.toString(), JSONObject().put("target", eff.targetSeatIndex).put("turns", eff.turnsRemaining))
                }
            })
        }
        if (session.extraRackSlotsBySeat.isNotEmpty()) {
            root.put("extraSlots", encodeIntMap(session.extraRackSlotsBySeat))
        }
        if (session.extraRackTurnsLeftBySeat.isNotEmpty()) {
            root.put("extraTurns", encodeIntMap(session.extraRackTurnsLeftBySeat))
        }
        if (session.extraTurnsQueuedBySeat.isNotEmpty()) {
            root.put("queuedTurns", encodeIntMap(session.extraTurnsQueuedBySeat))
        }
        if (session.scrambleImmunityTurnsBySeat.isNotEmpty()) {
            root.put("scrambleImm", encodeIntMap(session.scrambleImmunityTurnsBySeat))
        }
        root.put("bagRevTurns", session.bagRevealedTurnsLeft)
        root.put("frenzyCd", session.frenzyCooldownTurns)
        root.put("frenzyMs", session.frenzyRemainingMs)

        // Shifty fields
        session.pendingBoardShift?.let { ps ->
            root.put("pendingShift", JSONObject().apply {
                put("ax", ps.axis.name)
                put("i", ps.index)
                put("d", ps.direction.name)
                put("t", ps.triggerAfterTurnNumber)
                if (ps.kind != ShiftKind.LINE) put("k", ps.kind.name)
                if (ps.isRing) {
                    put("rx", ps.ringMinX)
                    put("ry", ps.ringMinY)
                    put("rs", ps.ringSize)
                }
            })
        }
        session.lastBoardShift?.let { ls ->
            root.put("lastShift", JSONObject().apply {
                put("ax", ls.axis.name)
                put("i", ls.index)
                put("d", ls.direction.name)
                put("t", ls.executedAfterTurnNumber)
                put("m", encodeCoords(ls.movedTileCoords))
                if (ls.kind != ShiftKind.LINE) put("k", ls.kind.name)
                if (ls.isRing) {
                    put("rx", ls.ringMinX)
                    put("ry", ls.ringMinY)
                    put("rs", ls.ringSize)
                }
            })
        }

        // Recent events & activations
        root.put("events", JSONArray().apply {
            session.recentEvents.takeLast(ItemModeEngine.MAX_RECENT_EVENTS).forEach { ev ->
                put(JSONObject().apply {
                    put("seq", ev.sequenceNumber)
                    put("s", ev.seatIndex)
                    put("a", ev.actorName)
                    put("m", ev.message)
                    ev.itemType?.let { put("it", it.name) }
                    put("act", ev.isItemActivation)
                })
            }
        })
        root.put("recentAct", JSONArray().apply {
            session.recentActivatedItems.takeLast(16).forEach { (seatIdx, type) ->
                put(JSONArray().put(seatIdx).put(type.name))
            }
        })

        // Turn history (last 80)
        root.put("history", JSONArray().apply {
            session.turnHistory.takeLast(80).forEach { rec ->
                put(encodeTurnRecord(rec))
            }
        })

        // Score breakdown entries (last 120)
        root.put("scoreEntries", JSONArray().apply {
            session.scoreEntries.takeLast(120).forEach { entry ->
                put(JSONObject().apply {
                    put("t", entry.turnNumber)
                    put("s", entry.seatIndex)
                    put("k", entry.kind.name)
                    put("ti", entry.title)
                    put("d", entry.totalDelta)
                    entry.note?.let { put("n", it) }
                    if (entry.parts.isNotEmpty()) {
                        put("p", JSONArray().apply {
                            entry.parts.forEach { part ->
                                put(JSONObject().put("l", part.label).put("v", part.points))
                            }
                        })
                    }
                })
            }
        })

        return root.toString()
    }

    fun decode(
        snapshotJson: String,
        installedLexicons: List<LexiconRef> = emptyList()
    ): ItemModeSession? = runCatching {
        val root = JSONObject(snapshotJson)
        if (root.optString("fmt") != FORMAT_MARKER) return null

        val rawRuleset = WireCodec.decodeRuleset(root.getJSONObject("ruleset"))
        val resolvedLexRefs = rawRuleset.lexiconRefs.ifEmpty {
            rawRuleset.languageCodes.mapNotNull { code ->
                installedLexicons.firstOrNull { it.languageCode.equals(code, ignoreCase = true) }
            }.ifEmpty { installedLexicons.take(1) }
        }
        val ruleset = rawRuleset.copy(lexiconRefs = resolvedLexRefs)

        // Board
        val bObj = root.getJSONObject("board")
        val w = bObj.getInt("w").coerceIn(4, 30)
        val h = bObj.getInt("h").coerceIn(4, 30)
        val sx0 = bObj.optInt("sx0", w / 2).coerceIn(0, w - 1)
        val sx1 = bObj.optInt("sx1", sx0).coerceIn(sx0, w - 1)
        val sy0 = bObj.optInt("sy0", h / 2).coerceIn(0, h - 1)
        val sy1 = bObj.optInt("sy1", sy0).coerceIn(sy0, h - 1)
        val bonuses = LinkedHashMap<Coord, BonusSquareType>()
        bObj.optJSONArray("bonuses")?.let { arr ->
            for (i in 0 until arr.length()) {
                val entry = arr.getJSONArray(i)
                val c = Coord(entry.getInt(0), entry.getInt(1))
                val type = runCatching { BonusSquareType.valueOf(entry.getString(2)) }.getOrNull()
                if (type != null) bonuses[c] = type
            }
        }
        val placed = LinkedHashMap<Coord, PlacedTile>()
        bObj.optJSONArray("placed")?.let { arr ->
            for (i in 0 until arr.length()) {
                val po = arr.getJSONObject(i)
                val c = Coord(po.getInt("x"), po.getInt("y"))
                val tile = decodeTile(po.getJSONObject("tile"))
                placed[c] = PlacedTile(c, tile, placedOnTurn = po.optInt("t", 1))
            }
        }
        val board = Board(
            width = w,
            height = h,
            topology = ruleset.topology,
            bonusSquares = bonuses,
            startZone = StartZone(sx0..sx1, sy0..sy1),
            placedTiles = placed
        )

        // Seats
        val seats = mutableListOf<PlayerSeat>()
        val seatsArr = root.getJSONArray("seats")
        for (i in 0 until seatsArr.length()) {
            val so = seatsArr.getJSONObject(i)
            val kind = runCatching { PlayerKind.valueOf(so.optString("k", "HUMAN")) }.getOrDefault(PlayerKind.HUMAN)
            val style = runCatching { AiStyle.valueOf(so.optString("style", "BALANCED")) }.getOrDefault(AiStyle.BALANCED)
            seats += PlayerSeat(
                seatIndex = so.getInt("i"),
                playerId = so.getString("id"),
                displayName = so.getString("n"),
                kind = kind,
                aiTier = if (so.has("tier")) so.getInt("tier") else null,
                aiStyle = style,
                aiRunnerPeerId = so.optString("runner", "").ifBlank { null }
            )
        }

        // Racks
        val racks = LinkedHashMap<Int, List<Tile>>()
        val racksObj = root.getJSONObject("racks")
        for (seat in seats) {
            val arr = racksObj.optJSONArray(seat.seatIndex.toString()) ?: JSONArray()
            val list = ArrayList<Tile>(arr.length())
            for (i in 0 until arr.length()) {
                list += decodeTile(arr.getJSONObject(i))
            }
            racks[seat.seatIndex] = list
        }

        // Scores & penalties
        val scores = decodeIntMap(root.optJSONObject("scores"))
        val penalties = decodeIntMap(root.optJSONObject("penalties"))

        // Bag
        val bag = mutableListOf<Tile>()
        root.optJSONArray("bag")?.let { arr ->
            for (i in 0 until arr.length()) {
                bag += decodeTile(arr.getJSONObject(i))
            }
        }

        // Pool & inventories
        val pool = mutableListOf<ItemType>()
        root.optJSONArray("pool")?.let { arr ->
            for (i in 0 until arr.length()) {
                runCatching { ItemType.valueOf(arr.getString(i)) }.getOrNull()?.let { pool += it }
            }
        }
        val inventories = LinkedHashMap<Int, List<ItemInstance>>()
        root.optJSONObject("inventories")?.let { invObj ->
            for (seat in seats) {
                val arr = invObj.optJSONArray(seat.seatIndex.toString()) ?: JSONArray()
                val list = ArrayList<ItemInstance>(arr.length())
                for (i in 0 until arr.length()) {
                    val io = arr.getJSONObject(i)
                    val type = runCatching { ItemType.valueOf(io.getString("type")) }.getOrNull() ?: continue
                    list += ItemInstance(io.getInt("id"), type)
                }
                inventories[seat.seatIndex] = list
            }
        }

        val bans = LinkedHashMap<String, Int>()
        root.optJSONObject("bans")?.let { bo ->
            val keys = bo.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                bans[k] = bo.optInt(k, 1)
            }
        }

        val peeks = LinkedHashMap<Int, PeekEffect>()
        root.optJSONObject("peeks")?.let { po ->
            val keys = po.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val seatIdx = k.toIntOrNull() ?: continue
                val eo = po.optJSONObject(k) ?: continue
                peeks[seatIdx] = PeekEffect(eo.getInt("target"), eo.optInt("turns", 1))
            }
        }

        val pendingShift = root.optJSONObject("pendingShift")?.let { po ->
            val ax = runCatching { Axis.valueOf(po.getString("ax")) }.getOrNull() ?: return@let null
            val dir = runCatching { ShiftDirection.valueOf(po.getString("d")) }.getOrNull() ?: return@let null
            val kind = runCatching { ShiftKind.valueOf(po.optString("k", ShiftKind.LINE.name)) }.getOrDefault(ShiftKind.LINE)
            ScheduledBoardShift(ax, po.getInt("i"), dir, po.getInt("t"), kind, po.optInt("rx", 0), po.optInt("ry", 0), po.optInt("rs", 0))
        }
        val lastShift = root.optJSONObject("lastShift")?.let { lo ->
            val ax = runCatching { Axis.valueOf(lo.getString("ax")) }.getOrNull() ?: return@let null
            val dir = runCatching { ShiftDirection.valueOf(lo.getString("d")) }.getOrNull() ?: return@let null
            val kind = runCatching { ShiftKind.valueOf(lo.optString("k", ShiftKind.LINE.name)) }.getOrDefault(ShiftKind.LINE)
            ExecutedBoardShift(ax, lo.getInt("i"), dir, lo.getInt("t"), decodeCoords(lo.optJSONArray("m")), kind, lo.optInt("rx", 0), lo.optInt("ry", 0), lo.optInt("rs", 0))
        }

        val events = mutableListOf<ItemEvent>()
        root.optJSONArray("events")?.let { arr ->
            for (i in 0 until arr.length()) {
                val eo = arr.getJSONObject(i)
                val itType = eo.optString("it", "").takeIf { it.isNotBlank() }
                    ?.let { runCatching { ItemType.valueOf(it) }.getOrNull() }
                events += ItemEvent(
                    sequenceNumber = eo.optInt("seq", i + 1),
                    seatIndex = eo.optInt("s", 0),
                    actorName = eo.optString("a", ""),
                    message = eo.optString("m", ""),
                    itemType = itType,
                    isItemActivation = eo.optBoolean("act", false)
                )
            }
        }
        val recentAct = mutableListOf<Pair<Int, ItemType>>()
        root.optJSONArray("recentAct")?.let { arr ->
            for (i in 0 until arr.length()) {
                val pair = arr.getJSONArray(i)
                val type = runCatching { ItemType.valueOf(pair.getString(1)) }.getOrNull() ?: continue
                recentAct += pair.getInt(0) to type
            }
        }

        val history = mutableListOf<TurnRecord>()
        root.optJSONArray("history")?.let { arr ->
            for (i in 0 until arr.length()) {
                decodeTurnRecord(arr.getJSONObject(i))?.let { history += it }
            }
        }

        val scoreEntries = mutableListOf<ScoreBreakdownEntry>()
        root.optJSONArray("scoreEntries")?.let { arr ->
            for (i in 0 until arr.length()) {
                val eo = arr.getJSONObject(i)
                val kind = runCatching { ScoreEntryKind.valueOf(eo.optString("k", "WORD_PLAY")) }
                    .getOrDefault(ScoreEntryKind.WORD_PLAY)
                val parts = mutableListOf<ScorePart>()
                eo.optJSONArray("p")?.let { pa ->
                    for (j in 0 until pa.length()) {
                        val po = pa.getJSONObject(j)
                        parts += ScorePart(po.optString("l", ""), po.optInt("v", 0))
                    }
                }
                scoreEntries += ScoreBreakdownEntry(
                    turnNumber = eo.optInt("t", 1),
                    seatIndex = eo.optInt("s", 0),
                    kind = kind,
                    title = eo.optString("ti", ""),
                    totalDelta = eo.optInt("d", 0),
                    parts = parts,
                    note = eo.optString("n", "").ifBlank { null }
                )
            }
        }

        ItemModeSession(
            sessionId = root.getString("sessionId"),
            ruleset = ruleset,
            board = board,
            seats = seats,
            racks = racks,
            scores = seats.associate { it.seatIndex to (scores[it.seatIndex] ?: 0) },
            tileBag = bag,
            nextTileId = root.optInt("nextTileId", 200),
            activeSeatIndex = root.optInt("activeSeatIndex", 0),
            turnNumber = root.optInt("turnNumber", 1),
            turnHistory = history,
            consecutiveScorelessTurns = root.optInt("consecutiveScorelessTurns", 0),
            isFinished = root.optBoolean("isFinished", false),
            endReason = root.optString("endReason", "").ifBlank { null },
            endgameRackPenalties = penalties,
            availablePool = pool.ifEmpty { ItemType.entries.filter { it.rarity.ordinal == 0 } },
            inventories = inventories,
            nextItemInstanceId = root.optInt("nextItemInstanceId", 1),
            itemsUsedThisTurn = root.optInt("itemsUsedThisTurn", 0),
            isOnBonusTurn = root.optBoolean("isOnBonusTurn", false),
            overwriteArmedSeat = if (root.has("overwriteSeat")) root.getInt("overwriteSeat") else null,
            doubleWordArmedSeat = if (root.has("doubleWordSeat")) root.getInt("doubleWordSeat") else null,
            cagedWordsArmedSeat = if (root.has("cagedArmedSeat")) root.getInt("cagedArmedSeat") else null,
            islandAnchorArmedSeat = if (root.has("islandArmedSeat")) root.getInt("islandArmedSeat") else null,
            wordStealTargetToThief = decodeIntMap(root.optJSONObject("wordSteal")),
            stackedCoords = decodeCoords(root.optJSONArray("stacked")),
            cagedCoords = decodeCoords(root.optJSONArray("caged")),
            itemDropCoords = decodeCoords(root.optJSONArray("drops")),
            bannedLetterTurnsLeft = bans,
            peekEffectsBySeat = peeks,
            extraRackSlotsBySeat = decodeIntMap(root.optJSONObject("extraSlots")),
            extraRackTurnsLeftBySeat = decodeIntMap(root.optJSONObject("extraTurns")),
            extraTurnsQueuedBySeat = decodeIntMap(root.optJSONObject("queuedTurns")),
            scrambleImmunityTurnsBySeat = decodeIntMap(root.optJSONObject("scrambleImm")),
            bagRevealedTurnsLeft = root.optInt("bagRevTurns", 0),
            frenzyCooldownTurns = root.optInt("frenzyCd", 0),
            frenzyRemainingMs = root.optLong("frenzyMs", 0L),
            recentEvents = events,
            recentActivatedItems = recentAct,
            scoreEntries = scoreEntries,
            pendingBoardShift = pendingShift,
            lastBoardShift = lastShift
        )
    }.getOrNull()

    private fun encodeTile(t: Tile): JSONObject = JSONObject().apply {
        put("id", t.id)
        put("s", t.symbol)
        put("p", t.points)
        if (t.isBlank) put("b", true)
        t.assignedBlankSymbol?.let { put("a", it) }
    }

    private fun decodeTile(o: JSONObject): Tile = Tile(
        id = o.getInt("id"),
        symbol = o.optString("s", ""),
        points = o.optInt("p", 0),
        isBlank = o.optBoolean("b", false),
        assignedBlankSymbol = o.optString("a", "").ifBlank { null }
    )

    private fun encodeCoords(coords: Set<Coord>): JSONArray = JSONArray().apply {
        coords.forEach { put(JSONArray().put(it.x).put(it.y)) }
    }

    private fun decodeCoords(arr: JSONArray?): Set<Coord> {
        if (arr == null) return emptySet()
        val out = LinkedHashSet<Coord>(arr.length())
        for (i in 0 until arr.length()) {
            val pair = arr.getJSONArray(i)
            out += Coord(pair.getInt(0), pair.getInt(1))
        }
        return out
    }

    private fun encodeIntMap(map: Map<Int, Int>): JSONObject = JSONObject().apply {
        map.forEach { (k, v) -> put(k.toString(), v) }
    }

    private fun decodeIntMap(o: JSONObject?): Map<Int, Int> {
        if (o == null) return emptyMap()
        val out = LinkedHashMap<Int, Int>()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val ki = k.toIntOrNull() ?: continue
            out[ki] = o.optInt(k, 0)
        }
        return out
    }

    private fun encodeTurnRecord(rec: TurnRecord): JSONObject = JSONObject().apply {
        put("t", rec.turnNumber)
        put("s", rec.seatIndex)
        put("pid", rec.playerId)
        put("d", rec.scoreDelta)
        put("ts", rec.timestampEpochMs)
        when (val a = rec.action) {
            is TurnAction.PlayWords -> {
                put("ak", "P")
                put("pl", JSONArray().apply {
                    a.placements.forEach { p ->
                        put(JSONObject().apply {
                            put("x", p.coord.x)
                            put("y", p.coord.y)
                            put("tid", p.tileId)
                            p.assignedBlankSymbol?.let { put("b", it) }
                        })
                    }
                })
            }
            is TurnAction.TileSwap -> {
                put("ak", "S")
                put("ids", JSONArray(a.tileIds))
            }
            TurnAction.Pass -> put("ak", "X")
            TurnAction.Resign -> put("ak", "R")
        }
        if (rec.formedWords.isNotEmpty()) {
            put("fw", JSONArray().apply {
                rec.formedWords.forEach { fw ->
                    put(JSONObject().apply {
                        put("w", fw.word)
                        put("ax", fw.axis.name)
                        put("sc", fw.score)
                        if (fw.isReversed) put("rev", true)
                        if (fw.bidirectionalBonus != BidirectionalWordBonus.NONE) put("bi", fw.bidirectionalBonus.name)
                        if (fw.coords.isNotEmpty()) {
                            put("cs", JSONArray().apply {
                                fw.coords.forEach { c -> put(JSONObject().apply { put("x", c.x); put("y", c.y) }) }
                            })
                        }
                        if (fw.tileSnapshots.isNotEmpty()) {
                            put("ts", JSONArray().apply {
                                fw.tileSnapshots.forEach { ts ->
                                    put(JSONObject().apply {
                                        put("x", ts.coord.x); put("y", ts.coord.y)
                                        put("id", ts.tileId); put("s", ts.symbol); put("p", ts.points)
                                        if (ts.isBlank) put("b", true)
                                    })
                                }
                            })
                        }
                    })
                }
            })
        }
    }

    private fun decodeTurnRecord(o: JSONObject): TurnRecord? = runCatching {
        val ak = o.optString("ak", "X")
        val action: TurnAction = when (ak) {
            "P" -> {
                val pls = mutableListOf<TilePlacementInput>()
                o.optJSONArray("pl")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val po = arr.getJSONObject(i)
                        pls += TilePlacementInput(
                            coord = Coord(po.getInt("x"), po.getInt("y")),
                            tileId = po.getInt("tid"),
                            assignedBlankSymbol = po.optString("b", "").ifBlank { null }
                        )
                    }
                }
                TurnAction.PlayWords(pls)
            }
            "S" -> {
                val ids = mutableListOf<Int>()
                o.optJSONArray("ids")?.let { arr ->
                    for (i in 0 until arr.length()) ids += arr.getInt(i)
                }
                TurnAction.TileSwap(ids)
            }
            "R" -> TurnAction.Resign
            else -> TurnAction.Pass
        }
        val words = mutableListOf<FormedWord>()
        o.optJSONArray("fw")?.let { arr ->
            for (i in 0 until arr.length()) {
                val wo = arr.getJSONObject(i)
                val ax = runCatching { Axis.valueOf(wo.optString("ax", "HORIZONTAL")) }.getOrDefault(Axis.HORIZONTAL)
                val bi = runCatching { BidirectionalWordBonus.valueOf(wo.optString("bi", "NONE")) }
                    .getOrDefault(BidirectionalWordBonus.NONE)
                val coords = buildList {
                    wo.optJSONArray("cs")?.let { ca ->
                        for (k in 0 until ca.length()) {
                            val co = ca.getJSONObject(k)
                            add(Coord(co.getInt("x"), co.getInt("y")))
                        }
                    }
                }
                val tileSnaps = buildList {
                    wo.optJSONArray("ts")?.let { ta ->
                        for (k in 0 until ta.length()) {
                            val to = ta.getJSONObject(k)
                            add(
                                FormedWordTile(
                                    coord = Coord(to.getInt("x"), to.getInt("y")),
                                    tileId = to.optInt("id", -1),
                                    symbol = to.optString("s", ""),
                                    points = to.optInt("p", 0),
                                    isBlank = to.optBoolean("b", false)
                                )
                            )
                        }
                    }
                }
                words += FormedWord(
                    word = wo.getString("w"),
                    axis = ax,
                    coords = coords,
                    score = wo.optInt("sc", 0),
                    isReversed = wo.optBoolean("rev", false),
                    bidirectionalBonus = bi,
                    tileSnapshots = tileSnaps
                )
            }
        }
        TurnRecord(
            turnNumber = o.optInt("t", 1),
            seatIndex = o.optInt("s", 0),
            playerId = o.optString("pid", ""),
            action = action,
            formedWords = words,
            scoreDelta = o.optInt("d", 0),
            timestampEpochMs = o.optLong("ts", System.currentTimeMillis())
        )
    }.getOrNull()
}
