package com.competitivewords.core.util

import com.competitivewords.core.engine.DeterministicBagReplay
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.RulesetPresets
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import kotlin.random.Random

/**
 * Shared deterministic PRNG shuffler so both devices generate identical tile bags and tile swaps
 * from a single compact 32-bit/64-bit [bagSeed] — eliminating the need to transmit racks, board
 * tiles, or the remaining tile bag over SMS/MMS/RCS or UHF.
 */
object DeterministicTileBag {
    fun generateSeed(): Long = Random.Default.nextInt(1, Int.MAX_VALUE).toLong()

    fun initialBag(ruleset: Ruleset, bagSeed: Long): List<Tile> {
        val dist = LanguageRegistry.resolveTileDistribution(ruleset)
        return dist.expandToBagTiles().shuffled(Random(bagSeed))
    }

    fun shuffleAfterSwap(
        remainingBag: List<Tile>,
        returnedTiles: List<Tile>,
        bagSeed: Long,
        turnNumber: Int
    ): List<Tile> {
        val swapSeed = bagSeed xor (turnNumber.toLong() * 0x9E3779B9L) xor 0x53574150L
        return (remainingBag + returnedTiles).shuffled(Random(swapSeed))
    }
}

/**
 * Ultra-compact `CWT3:` Bit-Packed Shared-Seed Move Log Codec.
 *
 * Instead of serializing the entire board, all racks, remaining bag, and turn word lists,
 * `CWT3:` stores ONLY:
 *  1. Match header: `bagSeed` (32-bit varint), 8-hex-char compact matchId, preset ID (1 byte)
 *     or custom ruleset protobuf, and compact seat descriptors (short name + 8-char ID tag + AI tier).
 *  2. Bit-packed move log:
 *     - Pass:   `00` (2 bits!)
 *     - Resign: `01` (2 bits!)
 *     - Swap:   `10` + `rackSize`-bit rack slot mask (9 bits for 7-tile rack!)
 *     - Play:   `11` + `anchorX` (4 bits) + `anchorY` (4 bits) + `axis` (1 bit) + `count-1` (3 bits)
 *               + `hasExtras` (1 bit) + `count × (rackSlot[3 bits] + optional blankSym[5 bits])`!
 *  3. Optional clock millis (only if `matchClock.mode != NONE`).
 *
 * Finally compressed with [CompactCompression.compressSmallest] (**Zstd Level 22** / Deflate-9 / Raw).
 * Typical 10-turn game compresses down to ~60–95 Base64URL characters — fitting in ONE single SMS!
 */
object SeededTurnCodec {

    private const val FORMAT_VERSION_V3: Int = 3
    private const val MAX_CLOCK_MILLIS: Long = 86_400_000L * 30L
    /** Version 6 stored clocks in whole seconds. */
    private const val FORMAT_VERSION_V6: Int = 6
    /** Version 7 stores clocks as zigzag-encoded signed milliseconds. */
    private const val FORMAT_VERSION: Int = 7
    private const val FLAG_PRESET_RULESET: Int = 1 shl 0
    private const val FLAG_HAS_CLOCK: Int = 1 shl 1
    private const val FLAG_HAS_OVERRIDES: Int = 1 shl 2
    private const val FLAG_ELO_FROZEN: Int = 1 shl 3

    private const val OP_PASS = 0
    private const val OP_RESIGN = 1
    private const val OP_SWAP = 2
    private const val OP_PLAY = 3

    private const val MAX_DECOMPRESSED_BYTES = 256 * 1024
    private const val MAX_RULESET_BYTES = 64 * 1024
    private const val MAX_OVERRIDE_WORDS = 500
    private const val MAX_TURNS = 2_000
    private const val MAX_SHORT_STRING_BYTES = 256
    private const val MAX_MATCH_ID_CHARS = 64
    private const val MAX_PLAYER_ID_CHARS = 64

    /**
     * Attempts to encode [state] into ultra-compact bit-packed shared-seed bytes + Zstd-22.
     * Returns `null` if [state] lacks a [MatchState.bagSeed], has an unresolved pending challenge,
     * or fails exact verification (caller then falls back cleanly to unseeded `CWT3:` protobuf).
     */
    fun tryEncodeCompressedBytes(state: MatchState, remainingBagTiles: List<Tile>): ByteArray? {
        val seed = state.bagSeed ?: return null
        if (state.pendingChallenge != null) return null
        if (state.seats.isEmpty() || state.seats.size > 4) return null

        val raw = runCatching { encodeBitPackedRaw(state, seed) }.getOrNull() ?: return null
        // Safety verification: confirm deterministic replay reproduces exact scores, active seat, turn count, and bag size
        val check = runCatching { decodeBitPackedRaw(raw) }.getOrNull() ?: return null
        if (check.state.turnNumber != state.turnNumber ||
            check.state.activeSeatIndex != state.activeSeatIndex ||
            check.state.status != state.status ||
            check.state.scores != state.scores ||
            check.remainingBagTiles.size != remainingBagTiles.size ||
            check.state.pendingBoardShift != state.pendingBoardShift ||
            check.state.lastBoardShift != state.lastBoardShift ||
            check.state.matchId != state.matchId ||
            // Rule values the codec clamps must survive unchanged, or the full-state format is needed.
            check.state.ruleset.fullRackBonus != state.ruleset.fullRackBonus ||
            check.state.ruleset.rackSize != state.ruleset.rackSize ||
            // Player IDs must survive too, or the importer's seat identity check rejects an honest turn.
            check.state.seats.map { it.playerId } != state.seats.map { it.playerId } ||
            // A replay can match the scores and bag size but still deal different tiles (e.g. a swap replayed
            // in a different rack order), so the racks and the ordered bag must match too.
            state.seats.any { seat -> rackKey(check.state.racks[seat.seatIndex]) != rackKey(state.racks[seat.seatIndex]) } ||
            check.remainingBagTiles.map { tileKey(it) } != remainingBagTiles.map { tileKey(it) } ||
            // Clocks are part of the transfer: a lossy round trip would change when a turn times out.
            (state.ruleset.matchClock.mode != MatchClockMode.NONE && state.remainingClockMillis.isNotEmpty() &&
                state.seats.any { seat ->
                    check.state.remainingClockMillis[seat.seatIndex] != (state.remainingClockMillis[seat.seatIndex] ?: 0L)
                })
        ) {
            return null
        }
        return CompactCompression.compressSmallest(raw)
    }

    fun decodeCompressedBytes(compressed: ByteArray): MessageTurnCodec.DecodedTurn {
        val raw = CompactCompression.decompress(compressed, maxOutputBytes = MAX_DECOMPRESSED_BYTES)
        return decodeBitPackedRaw(raw)
    }

    /** Decodes an already-decompressed body, for callers that inflated it to read the version byte. */
    internal fun decodeDecompressedBytes(raw: ByteArray): MessageTurnCodec.DecodedTurn {
        require(raw.size <= MAX_DECOMPRESSED_BYTES) { "CWT3 payload exceeds limit" }
        return decodeBitPackedRaw(raw)
    }

    private val presetsById: Map<RulesetPresets.PresetId, Ruleset> by lazy {
        RulesetPresets.allPresets().associate { it.id to it.ruleset }
    }

    private fun presetRuleset(id: RulesetPresets.PresetId): Ruleset =
        presetsById[id] ?: Ruleset.classic()

    private fun matchBuiltInPreset(ruleset: Ruleset): RulesetPresets.PresetId? {
        for (presetId in RulesetPresets.PresetId.entries) {
            val base = presetRuleset(presetId)
            if (ruleset.boardWidth == base.boardWidth &&
                ruleset.boardHeight == base.boardHeight &&
                ruleset.topology == base.topology &&
                ruleset.bonusLayout == base.bonusLayout &&
                ruleset.languageCodes == base.languageCodes &&
                ruleset.splitDigraphsInMixedLanguage == base.splitDigraphsInMixedLanguage &&
                ruleset.autoScaleTileBag == base.autoScaleTileBag &&
                ruleset.targetTileBagSize == base.targetTileBagSize &&
                ruleset.customTileDistribution == base.customTileDistribution &&
                ruleset.rackSize == base.rackSize &&
                ruleset.fullRackBonus == base.fullRackBonus &&
                ruleset.scorelessTurnsMultiplier == base.scorelessTurnsMultiplier &&
                ruleset.minBagSizeForSwap == base.minBagSizeForSwap &&
                ruleset.matchClock == base.matchClock &&
                ruleset.wordOverrides.addedWords == base.wordOverrides.addedWords &&
                ruleset.wordOverrides.bannedWords == base.wordOverrides.bannedWords &&
                ruleset.overrideLock == base.overrideLock &&
                ruleset.freePlayHonorRules == base.freePlayHonorRules &&
                ruleset.challengePolicy == base.challengePolicy &&
                ruleset.allowReverseHorizontal == base.allowReverseHorizontal &&
                ruleset.allowReverseVertical == base.allowReverseVertical &&
                ruleset.doubleBidirectionalWords == base.doubleBidirectionalWords &&
                ruleset.triplePalindromeWords == base.triplePalindromeWords &&
                ruleset.allowStealBlank == base.allowStealBlank &&
                ruleset.mysteryBonusSquares == base.mysteryBonusSquares &&
                ruleset.handicapBlankDeficit == base.handicapBlankDeficit &&
                ruleset.shiftyIntervalTurns == base.shiftyIntervalTurns &&
                ruleset.shiftyLineShiftsEnabled == base.shiftyLineShiftsEnabled &&
                ruleset.shiftyRingRotationEnabled == base.shiftyRingRotationEnabled &&
                ruleset.shiftyRingCenterOnly == base.shiftyRingCenterOnly
            ) {
                return presetId
            }
        }
        return null
    }

    private fun encodeBitPackedRaw(state: MatchState, bagSeed: Long): ByteArray {
        val ruleset = state.ruleset
        val preset = matchBuiltInPreset(ruleset)
        val hasClock = ruleset.matchClock.mode != MatchClockMode.NONE && state.remainingClockMillis.isNotEmpty()
        val hasExtraOverrides = state.activeOverrides.addedWords != ruleset.wordOverrides.addedWords ||
            state.activeOverrides.bannedWords != ruleset.wordOverrides.bannedWords

        val headerOut = ByteArrayOutputStream(64)
        var flags = 0
        if (preset != null) flags = flags or FLAG_PRESET_RULESET
        if (hasClock) flags = flags or FLAG_HAS_CLOCK
        if (hasExtraOverrides) flags = flags or FLAG_HAS_OVERRIDES
        if (state.eloFrozen) flags = flags or FLAG_ELO_FROZEN

        headerOut.write(FORMAT_VERSION)
        headerOut.write(flags)
        writeVarLong(headerOut, bagSeed)
        writeShortString(headerOut, compactMatchId(state.matchId))

        if (preset != null) {
            headerOut.write(preset.ordinal)
        } else {
            val rulesetBytes = RulesetCodec.encodeProtoBytes(ruleset)
            writeVarInt(headerOut, rulesetBytes.size)
            headerOut.write(rulesetBytes)
        }

        // Compact seats (count + per-seat flags, full playerId up to MAX_PLAYER_ID_CHARS, short displayName).
        // Full IDs let importers run their same-match seat identity check against the full match ID.
        headerOut.write(state.seats.size)
        for (seat in state.seats) {
            val isAi = seat.kind == PlayerKind.AI
            val tier = (seat.aiTier ?: 5).coerceIn(1, 12)
            val styleOrd = seat.aiStyle.ordinal.coerceIn(0, 3)
            val seatByte = (if (isAi) 0x80 else 0) or ((styleOrd and 0x03) shl 4) or (tier and 0x0F)
            headerOut.write(seatByte)
            writeShortString(headerOut, seat.playerId.take(MAX_PLAYER_ID_CHARS))
            writeShortString(headerOut, seat.displayName.take(18))
        }

        if (hasExtraOverrides) {
            writeVarInt(headerOut, state.activeOverrides.addedWords.size)
            for (w in state.activeOverrides.addedWords.sorted()) writeShortString(headerOut, w)
            writeVarInt(headerOut, state.activeOverrides.bannedWords.size)
            for (w in state.activeOverrides.bannedWords.sorted()) writeShortString(headerOut, w)
        }

        if (hasClock) {
            for (seat in state.seats) {
                val ms = state.remainingClockMillis[seat.seatIndex] ?: 0L
                writeVarLong(headerOut, (ms shl 1) xor (ms shr 63))
            }
        }

        // Simulate deterministic initial state so each Play/Swap references exact pre-move rack slot indices!
        val initBag = DeterministicTileBag.initialBag(ruleset, bagSeed)
        val deal = DeterministicBagReplay.createMatchFromOrderedBag(
            matchId = compactMatchId(state.matchId),
            ruleset = ruleset.copy(freePlayHonorRules = true),
            seats = normalizeSeats(state.seats),
            orderedBag = initBag
        )
        var simState = deal.state
        var simBag = deal.remainingBag
        val emptyLex = CompositeLexicon(emptyList(), splitDigraphs = false)

        val dist = LanguageRegistry.resolveTileDistribution(ruleset)
        val nonBlankSymbols = dist.nonBlankSymbols
        val symIndexMap = nonBlankSymbols.withIndex().associate { (i, s) -> s.uppercase() to i }

        val xBits = bitWidth((ruleset.boardWidth - 1).coerceAtLeast(1))
        val yBits = bitWidth((ruleset.boardHeight - 1).coerceAtLeast(1))
        val rackBits = bitWidth((ruleset.rackSize - 1).coerceAtLeast(1))
        val blankSymBits = bitWidth((nonBlankSymbols.size - 1).coerceAtLeast(1))

        writeVarInt(headerOut, state.turnHistory.size)
        val bits = BitWriter()

        for (rec in state.turnHistory) {
            val seatIdx = simState.activeSeatIndex
            require(seatIdx == rec.seatIndex) { "Seat sequence diverged at turn ${rec.turnNumber}" }
            val currentRack = simState.racks[seatIdx].orEmpty()

            when (val act = rec.action) {
                TurnAction.Pass -> {
                    bits.write(OP_PASS, 2)
                    simState = MatchEngine.applyPass(simState, seatIdx, timestampEpochMs = rec.timestampEpochMs)
                }
                TurnAction.Resign -> {
                    bits.write(OP_RESIGN, 2)
                    simState = MatchEngine.applyResign(simState, seatIdx, timestampEpochMs = rec.timestampEpochMs)
                }
                is TurnAction.TileSwap -> {
                    bits.write(OP_SWAP, 2)
                    val idSet = act.tileIds.toSet()
                    var mask = 0
                    for (i in 0 until ruleset.rackSize) {
                        val tile = currentRack.getOrNull(i)
                        if (tile != null && tile.id in idSet) {
                            mask = mask or (1 shl i)
                        }
                    }
                    bits.write(mask, ruleset.rackSize)
                    val returned = currentRack.filter { it.id in idSet }
                    simBag = DeterministicTileBag.shuffleAfterSwap(simBag, returned, bagSeed, simState.turnNumber)
                    val (drawn, nextBag) = DeterministicBagReplay.drawNext(simBag, returned.size)
                    simBag = nextBag
                    simState = MatchEngine.applyTileSwap(simState, seatIdx, act.tileIds, drawn, timestampEpochMs = rec.timestampEpochMs)
                }
                is TurnAction.PlayWords -> {
                    bits.write(OP_PLAY, 2)
                    val (anchor, axis, orderedPlacements) = canonicalizePlayGeometry(
                        board = simState.board,
                        placements = act.placements
                    ) ?: throw IllegalStateException("Non-canonical placement geometry")

                    bits.write(anchor.x, xBits)
                    bits.write(anchor.y, yBits)
                    bits.write(if (axis == Axis.VERTICAL) 1 else 0, 1)
                    bits.write(orderedPlacements.size - 1, rackBits)

                    val hasExtras = act.blankExchanges.isNotEmpty() || act.chosenLoopStarts.isNotEmpty()
                    bits.write(if (hasExtras) 1 else 0, 1)
                    if (hasExtras) {
                        bits.write(act.blankExchanges.size.coerceAtMost(7), 3)
                        for (ex in act.blankExchanges) {
                            val rSlot = currentRack.indexOfFirst { it.id == ex.rackTileId }
                            require(rSlot >= 0) { "Blank exchange tile missing from rack" }
                            bits.write(ex.boardCoord.x, xBits)
                            bits.write(ex.boardCoord.y, yBits)
                            bits.write(rSlot, rackBits)
                        }
                        bits.write(act.chosenLoopStarts.size.coerceAtMost(3), 2)
                        for ((k, startIdx) in act.chosenLoopStarts.entries.sortedBy { it.key }) {
                            val isVert = k.startsWith("V", ignoreCase = true)
                            bits.write(if (isVert) 1 else 0, 1)
                            bits.write(startIdx, if (isVert) yBits else xBits)
                        }
                    }

                    // Determine effective rack after optional blank exchanges
                    val effectiveRack = if (act.blankExchanges.isNotEmpty()) {
                        MatchEngine.applyBlankExchanges(simState.board, currentRack, act.blankExchanges)?.second
                            ?: throw IllegalStateException("Blank exchange failed during encode")
                    } else {
                        currentRack
                    }
                    val rackIndexById = effectiveRack.withIndex().associate { (i, t) -> t.id to i }
                    for (pl in orderedPlacements) {
                        val slot = rackIndexById[pl.tileId]
                            ?: throw IllegalStateException("Played tile ${pl.tileId} missing from deterministic rack")
                        bits.write(slot, rackBits)
                        val tile = effectiveRack[slot]
                        if (tile.isBlank) {
                            val symIdx = symIndexMap[pl.assignedBlankSymbol?.uppercase()]
                                ?: throw IllegalStateException("Unknown blank symbol: ${pl.assignedBlankSymbol}")
                            bits.write(symIdx, blankSymBits)
                        }
                    }

                    val (drawn, nextBag) = DeterministicBagReplay.drawNext(simBag, orderedPlacements.size)
                    simBag = nextBag
                    simState = MatchEngine.applyPlayWords(
                        state = simState,
                        seatIndex = seatIdx,
                        action = act,
                        lexicon = emptyLex,
                        drawnReplacementTiles = drawn,
                        timestampEpochMs = rec.timestampEpochMs
                    )
                }
            }
        }

        val bitBytes = bits.toByteArray()
        headerOut.write(bitBytes)
        return headerOut.toByteArray()
    }

    private fun decodeBitPackedRaw(raw: ByteArray): MessageTurnCodec.DecodedTurn {
        val inp = ByteReader(raw)
        val version = inp.readByte()
        require(version == FORMAT_VERSION || version == FORMAT_VERSION_V6 || version == FORMAT_VERSION_V3) {
            "Unsupported CWT3 format version: $version"
        }
        val flags = inp.readByte()
        val bagSeed = inp.readVarLong()
        val matchId = inp.readShortString()

        val baseRuleset = if ((flags and FLAG_PRESET_RULESET) != 0) {
            val presetOrd = inp.readByte()
            val presetId = RulesetPresets.PresetId.entries.getOrElse(presetOrd) { RulesetPresets.PresetId.STANDARD }
            presetRuleset(presetId)
        } else {
            val len = inp.readVarInt()
            require(len in 1..MAX_RULESET_BYTES) { "Invalid CWT3 ruleset size: $len" }
            val rBytes = inp.readBytes(len)
            RulesetCodec.decodeProtoBytes(rBytes, newId = "cwt3-$matchId")
        }

        val seatCount = inp.readByte()
        require(seatCount in 1..4) { "Invalid CWT3 seat count: $seatCount" }
        val seats = (0 until seatCount).map { idx ->
            val seatByte = inp.readByte()
            val isAi = (seatByte and 0x80) != 0
            val styleOrd = (seatByte ushr 4) and 0x03
            val tier = (seatByte and 0x0F).coerceIn(1, 12)
            val playerId = inp.readShortString().ifBlank { "seat-$idx" }.take(MAX_PLAYER_ID_CHARS)
            val name = inp.readShortString().ifBlank { "Player ${idx + 1}" }.take(40)
            PlayerSeat(
                seatIndex = idx,
                playerId = playerId,
                displayName = name,
                kind = if (isAi) PlayerKind.AI else PlayerKind.HUMAN,
                aiTier = if (isAi) tier else null,
                aiStyle = AiStyle.entries.getOrElse(styleOrd) { AiStyle.BALANCED }
            )
        }

        val activeOverrides = if ((flags and FLAG_HAS_OVERRIDES) != 0) {
            val addCount = inp.readVarInt()
            require(addCount in 0..MAX_OVERRIDE_WORDS) { "Invalid CWT3 added override count: $addCount" }
            val added = LinkedHashSet<String>(minOf(addCount, 64))
            repeat(addCount) { added += inp.readShortString(64) }
            val banCount = inp.readVarInt()
            require(banCount in 0..MAX_OVERRIDE_WORDS) { "Invalid CWT3 banned override count: $banCount" }
            val banned = LinkedHashSet<String>(minOf(banCount, 64))
            repeat(banCount) { banned += inp.readShortString(64) }
            WordOverrideList(id = "cwt3-ov", name = "Overrides", addedWords = added, bannedWords = banned)
        } else {
            baseRuleset.wordOverrides
        }

        val clockMillis = LinkedHashMap<Int, Long>()
        if ((flags and FLAG_HAS_CLOCK) != 0) {
            for (s in seats) {
                clockMillis[s.seatIndex] = if (version >= FORMAT_VERSION) {
                    val zz = inp.readVarLong()
                    ((zz ushr 1) xor -(zz and 1L)).coerceIn(-MAX_CLOCK_MILLIS, MAX_CLOCK_MILLIS)
                } else {
                    inp.readVarLong().coerceIn(0L, 86_400L * 30L) * 1000L
                }
            }
        }

        val turnCount = inp.readVarInt()
        require(turnCount in 0..MAX_TURNS) { "Invalid CWT3 turn count: $turnCount" }
        val remainingBits = (raw.size - inp.position).toLong() * 8L
        require(turnCount.toLong() * 2L <= remainingBits) { "CWT3 turn count exceeds available bit payload" }
        val bits = BitReader(raw, inp.position)

        val initBag = DeterministicTileBag.initialBag(baseRuleset, bagSeed)
        val deal = DeterministicBagReplay.createMatchFromOrderedBag(
            matchId = matchId,
            ruleset = baseRuleset.copy(freePlayHonorRules = true),
            seats = seats,
            orderedBag = initBag
        )
        var simState = deal.state.copy(activeOverrides = activeOverrides)
        var simBag = deal.remainingBag
        val emptyLex = CompositeLexicon(emptyList(), splitDigraphs = false)

        val dist = LanguageRegistry.resolveTileDistribution(baseRuleset)
        val nonBlankSymbols = dist.nonBlankSymbols
        val xBits = bitWidth((baseRuleset.boardWidth - 1).coerceAtLeast(1))
        val yBits = bitWidth((baseRuleset.boardHeight - 1).coerceAtLeast(1))
        val rackBits = bitWidth((baseRuleset.rackSize - 1).coerceAtLeast(1))
        val blankSymBits = bitWidth((nonBlankSymbols.size - 1).coerceAtLeast(1))

        for (t in 0 until turnCount) {
            val seatIdx = simState.activeSeatIndex
            val currentRack = simState.racks[seatIdx].orEmpty()
            val op = bits.read(2)
            when (op) {
                OP_PASS -> {
                    simState = MatchEngine.applyPass(simState, seatIdx, timestampEpochMs = 0L)
                }
                OP_RESIGN -> {
                    simState = MatchEngine.applyResign(simState, seatIdx, timestampEpochMs = 0L)
                }
                OP_SWAP -> {
                    val mask = bits.read(baseRuleset.rackSize)
                    val swappedIds = mutableListOf<Int>()
                    val returned = mutableListOf<Tile>()
                    for (i in 0 until baseRuleset.rackSize) {
                        if ((mask and (1 shl i)) != 0) {
                            val tile = currentRack.getOrNull(i)
                            if (tile != null) {
                                swappedIds += tile.id
                                returned += tile
                            }
                        }
                    }
                    simBag = DeterministicTileBag.shuffleAfterSwap(simBag, returned, bagSeed, simState.turnNumber)
                    val (drawn, nextBag) = DeterministicBagReplay.drawNext(simBag, returned.size)
                    simBag = nextBag
                    simState = MatchEngine.applyTileSwap(simState, seatIdx, swappedIds, drawn, timestampEpochMs = 0L)
                }
                OP_PLAY -> {
                    val ax = bits.read(xBits)
                    val ay = bits.read(yBits)
                    require(ax in 0 until baseRuleset.boardWidth && ay in 0 until baseRuleset.boardHeight) {
                        "CWT3 play anchor out of board bounds: ($ax,$ay)"
                    }
                    val axis = if (bits.read(1) == 1) Axis.VERTICAL else Axis.HORIZONTAL
                    val count = bits.read(rackBits) + 1
                    val hasExtras = bits.read(1) == 1

                    val blankExchanges = mutableListOf<BlankExchange>()
                    val loopStarts = LinkedHashMap<String, Int>()
                    if (hasExtras) {
                        val exCount = bits.read(3)
                        for (e in 0 until exCount) {
                            val bx = bits.read(xBits)
                            val by = bits.read(yBits)
                            require(bx in 0 until baseRuleset.boardWidth && by in 0 until baseRuleset.boardHeight) {
                                "CWT3 blank exchange coordinate out of bounds: ($bx,$by)"
                            }
                            val rSlot = bits.read(rackBits)
                            val tile = currentRack.getOrNull(rSlot)
                                ?: throw IllegalStateException("Invalid blank exchange rack slot $rSlot")
                            blankExchanges += BlankExchange(Coord(bx, by), tile.id)
                        }
                        val lCount = bits.read(2)
                        for (l in 0 until lCount) {
                            val isVert = bits.read(1) == 1
                            val startIdx = bits.read(if (isVert) yBits else xBits)
                            val maxAxis = if (isVert) baseRuleset.boardHeight else baseRuleset.boardWidth
                            require(startIdx in 0 until maxAxis) { "CWT3 loop start out of bounds: $startIdx" }
                            loopStarts[if (isVert) "V:$ax" else "H:$ay"] = startIdx
                        }
                    }

                    val effectiveRack = if (blankExchanges.isNotEmpty()) {
                        MatchEngine.applyBlankExchanges(simState.board, currentRack, blankExchanges)?.second
                            ?: throw IllegalStateException("Blank exchange failed during decode")
                    } else {
                        currentRack
                    }
                    require(count in 1..effectiveRack.size) { "Invalid CWT3 play tile count: $count" }
                    val targetCoords = resolveEmptyCoordsAlongAxis(
                        board = simState.board,
                        anchor = Coord(ax, ay),
                        axis = axis,
                        count = count
                    )
                    val placements = mutableListOf<TilePlacementInput>()
                    for (i in 0 until count) {
                        val slot = bits.read(rackBits)
                        val tile = effectiveRack.getOrNull(slot)
                            ?: throw IllegalStateException("Invalid played rack slot $slot")
                        val assignedBlank = if (tile.isBlank) {
                            val symIdx = bits.read(blankSymBits)
                            nonBlankSymbols.getOrElse(symIdx) { "A" }
                        } else {
                            null
                        }
                        placements += TilePlacementInput(
                            coord = targetCoords[i],
                            tileId = tile.id,
                            assignedBlankSymbol = assignedBlank
                        )
                    }

                    val (drawn, nextBag) = DeterministicBagReplay.drawNext(simBag, count)
                    simBag = nextBag
                    simState = MatchEngine.applyPlayWords(
                        state = simState,
                        seatIndex = seatIdx,
                        action = TurnAction.PlayWords(
                            placements = placements,
                            chosenLoopStarts = loopStarts,
                            blankExchanges = blankExchanges
                        ),
                        lexicon = emptyLex,
                        drawnReplacementTiles = drawn,
                        timestampEpochMs = 0L
                    )
                }
            }
        }

        val finalState = simState.copy(
            ruleset = baseRuleset,
            activeOverrides = activeOverrides,
            remainingClockMillis = if (clockMillis.isNotEmpty()) clockMillis else simState.remainingClockMillis,
            bagSeed = bagSeed,
            eloFrozen = (flags and FLAG_ELO_FROZEN) != 0
        )
        return MessageTurnCodec.DecodedTurn(state = finalState, remainingBagTiles = simBag)
    }

    private fun canonicalizePlayGeometry(
        board: Board,
        placements: List<TilePlacementInput>
    ): Triple<Coord, Axis, List<TilePlacementInput>>? {
        if (placements.isEmpty()) return null
        if (placements.size == 1) {
            return Triple(placements[0].coord, Axis.HORIZONTAL, placements)
        }
        val sameRow = placements.all { it.coord.y == placements[0].coord.y }
        val sameCol = placements.all { it.coord.x == placements[0].coord.x }
        val axis = when {
            sameRow -> Axis.HORIZONTAL
            sameCol -> Axis.VERTICAL
            else -> return null
        }

        // Try each placed square as the stepping anchor so both flat and wrapped torus plays match cleanly
        val byCoord = placements.associateBy { it.coord }
        val candidates = if (axis == Axis.HORIZONTAL) {
            placements.sortedBy { it.coord.x }
        } else {
            placements.sortedBy { it.coord.y }
        }
        for (start in candidates) {
            val stepped = resolveEmptyCoordsAlongAxis(board, start.coord, axis, placements.size)
            if (stepped.size == placements.size && stepped.all { it in byCoord }) {
                return Triple(start.coord, axis, stepped.map { byCoord.getValue(it) })
            }
        }
        return null
    }

    private fun resolveEmptyCoordsAlongAxis(
        board: Board,
        anchor: Coord,
        axis: Axis,
        count: Int
    ): List<Coord> {
        val out = ArrayList<Coord>(count)
        var cur: Coord? = anchor
        var guard = 0
        val maxSteps = maxOf(board.width, board.height) + 2
        while (cur != null && out.size < count && guard < maxSteps) {
            if (board.tileAt(cur) == null && !board.isBlocked(cur)) {
                out += cur
            }
            cur = board.topology.step(cur, axis, 1, board.width, board.height)
            guard++
        }
        require(out.size == count) { "Could not resolve $count empty squares from $anchor along $axis" }
        return out
    }

    /**
     * The full match ID is kept so importers can run their same-match stale-turn checks. IDs longer than
     * the field allows can't round-trip, and [tryEncodeCompressedBytes] then falls back to the full-state format.
     */
    private fun compactMatchId(id: String): String = id.trim().take(MAX_MATCH_ID_CHARS).ifBlank { "cwmatch1" }

    private fun tileKey(t: Tile): String = (if (t.isBlank) "?" else "") + t.symbol + ":" + t.points

    private fun rackKey(rack: List<Tile>?): List<String> = rack.orEmpty().map { tileKey(it) }.sorted()

    private fun normalizeSeats(seats: List<PlayerSeat>): List<PlayerSeat> =
        seats.map { it.copy(playerId = it.playerId.take(MAX_PLAYER_ID_CHARS), displayName = it.displayName.take(20)) }

    private fun bitWidth(maxVal: Int): Int {
        var bits = 1
        while ((1 shl bits) - 1 < maxVal) bits++
        return bits
    }

    private fun writeVarInt(out: ByteArrayOutputStream, value: Int) {
        var v = value
        while ((v and 0x7F.inv()) != 0) {
            out.write((v and 0x7F) or 0x80)
            v = v ushr 7
        }
        out.write(v and 0x7F)
    }

    private fun writeVarLong(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while ((v and 0x7FL.inv()) != 0L) {
            out.write(((v and 0x7FL) or 0x80L).toInt())
            v = v ushr 7
        }
        out.write((v and 0x7FL).toInt())
    }

    private fun writeShortString(out: ByteArrayOutputStream, s: String) {
        val bytes = s.toByteArray(StandardCharsets.UTF_8)
        writeVarInt(out, bytes.size)
        out.write(bytes)
    }

    private class ByteReader(private val data: ByteArray) {
        var position: Int = 0
            private set

        fun readByte(): Int {
            require(position < data.size) { "Unexpected EOF" }
            return data[position++].toInt() and 0xFF
        }

        fun readBytes(len: Int): ByteArray {
            require(len >= 0 && len <= data.size - position) { "Invalid slice len=$len" }
            val out = data.copyOfRange(position, position + len)
            position += len
            return out
        }

        fun readVarInt(): Int {
            var res = 0
            var shift = 0
            while (shift < 35) {
                val b = readByte()
                res = res or ((b and 0x7F) shl shift)
                if ((b and 0x80) == 0) return res
                shift += 7
            }
            throw IllegalArgumentException("Malformed varint")
        }

        fun readVarLong(): Long {
            var res = 0L
            var shift = 0
            while (shift < 70) {
                val b = readByte()
                res = res or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return res
                shift += 7
            }
            throw IllegalArgumentException("Malformed varlong")
        }

        fun readShortString(maxBytes: Int = MAX_SHORT_STRING_BYTES): String {
            val len = readVarInt()
            require(len in 0..maxBytes) { "CWT3 string length exceeds limit: $len" }
            return String(readBytes(len), StandardCharsets.UTF_8)
        }
    }

    private class BitWriter {
        private val out = ByteArrayOutputStream(64)
        private var currentByte = 0
        private var bitCount = 0

        fun write(value: Int, numBits: Int) {
            for (i in (numBits - 1) downTo 0) {
                currentByte = (currentByte shl 1) or ((value ushr i) and 1)
                bitCount++
                if (bitCount == 8) {
                    out.write(currentByte)
                    currentByte = 0
                    bitCount = 0
                }
            }
        }

        fun toByteArray(): ByteArray {
            if (bitCount > 0) {
                out.write(currentByte shl (8 - bitCount))
            }
            return out.toByteArray()
        }
    }

    private class BitReader(private val data: ByteArray, startByteOffset: Int) {
        private var bytePos = startByteOffset
        private var bitPos = 0

        fun read(numBits: Int): Int {
            var res = 0
            for (i in 0 until numBits) {
                require(bytePos < data.size) { "Unexpected EOF in bit stream" }
                val bit = ((data[bytePos].toInt() and 0xFF) ushr (7 - bitPos)) and 1
                res = (res shl 1) or bit
                bitPos++
                if (bitPos == 8) {
                    bitPos = 0
                    bytePos++
                }
            }
            return res
        }
    }
}
