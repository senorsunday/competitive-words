package com.competitivewords.core.util

import com.competitivewords.core.tiles.TileRatioPresets
import com.competitivewords.core.model.*
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.math.roundToInt

/**
 * Pure-Kotlin, zero-dependency compact share-code codec for [Ruleset] export/import and QR/NFC sharing.
 *
 * - Current v2 wire format (Protocol Buffers v3): `CW2:<base64url(raw-deflate(protobuf-bytes))>`
 * - Legacy v1 wire format (key-value text):       `CW1:<base64url(raw-deflate(utf8-key-value-lines))>`
 *
 * Both `CW2:` (forward-compatible proto3 with unknown-field skipping) and legacy `CW1:` decode
 * transparently so shared codes never break across app versions.
 */
object RulesetCodec {

    const val PREFIX_V2 = "CW2:"
    const val PREFIX_V1 = "CW1:"
    const val PREFIX = PREFIX_V2
    const val DEEP_LINK_PREFIX = "competitivewords://ruleset?data="
    const val WEB_REDIRECT_PREFIX = "${ShareLinkFormat.GITHUB_PAGES_BASE_URL}/ruleset/#data="
    private const val MAX_DECOMPRESSED_BYTES = 128 * 1024

    fun buildDeepLink(
        code: String,
        format: ShareLinkFormat = ShareLinkFormat.DIRECT_URI
    ): String = ShareLinkFormat.buildLink("ruleset", code, format)

    private const val MAX_SCORELESS_TURNS_MULTIPLIER = 10
    private const val MAX_FULL_RACK_BONUS = 1_000
    private const val FLAG_FREE_PLAY = 1 shl 0
    private const val FLAG_OVERRIDE_LOCK = 1 shl 1
    private const val FLAG_REV_H = 1 shl 2
    private const val FLAG_REV_V = 1 shl 3
    private const val FLAG_BIDIR = 1 shl 4
    private const val FLAG_PALINDROME = 1 shl 5
    private const val FLAG_STEAL_BLANK = 1 shl 6
    private const val FLAG_MYSTERY_BONUS = 1 shl 7
    private const val FLAG_SHIFTY_NO_LINES = 1 shl 8
    private const val FLAG_SHIFTY_RING = 1 shl 9
    private const val FLAG_SHIFTY_RING_CENTER = 1 shl 10

    fun encode(ruleset: Ruleset): String {
        val protoBytes = encodeProtoBytes(ruleset)
        // decode() refuses more than this after inflation; don't hand out a code it can't import.
        require(protoBytes.size <= MAX_DECOMPRESSED_BYTES) {
            "This ruleset is too large to share (${protoBytes.size / 1024} KB; limit ${MAX_DECOMPRESSED_BYTES / 1024} KB). Remove some word overrides."
        }
        val compressed = deflateRaw(protoBytes)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(compressed)
        return PREFIX_V2 + encoded
    }

    fun encodeProtoBytes(ruleset: Ruleset): ByteArray = ProtoWire.encode {
        writeString(1, Ruleset.sanitizeName(ruleset.name))
        writeUInt32(2, ruleset.boardWidth)
        writeUInt32(3, ruleset.boardHeight)
        writeBool(4, ruleset.topology.wrapHorizontal)
        writeBool(5, ruleset.topology.wrapVertical)
        writeUInt32(6, ruleset.bonusLayout.kind.ordinal)
        if (ruleset.bonusLayout.kind == BonusLayoutKind.REPEATING_GEOMETRIC) {
            writeUInt32(7, ruleset.bonusLayout.geometricPattern.ordinal)
        }
        if (ruleset.bonusLayout.seed != 42L) {
            writeSInt64(8, ruleset.bonusLayout.seed)
        }
        if (ruleset.bonusLayout.customOverrides.isNotEmpty()) {
            val sortedOverrides = ruleset.bonusLayout.customOverrides.entries
                .sortedWith(compareBy<Map.Entry<Coord, BonusSquareType>> { it.key.y }.thenBy { it.key.x })
            val packed = ByteArray(sortedOverrides.size * 3)
            sortedOverrides.forEachIndexed { idx, (coord, bonus) ->
                val off = idx * 3
                packed[off] = coord.x.toByte()
                packed[off + 1] = coord.y.toByte()
                packed[off + 2] = bonus.ordinal.toByte()
            }
            writeBytes(26, packed)
        }
        for (lang in ruleset.languageCodes) {
            writeString(10, lang)
        }
        writeBool(11, !ruleset.splitDigraphsInMixedLanguage)
        writeBool(12, !ruleset.autoScaleTileBag)
        if (!ruleset.autoScaleTileBag) {
            ruleset.targetTileBagSize?.let { writeUInt32(13, it) }
        }
        if (ruleset.rackSize != 7) writeUInt32(14, ruleset.rackSize)
        if (ruleset.fullRackBonus != 50) writeUInt32(15, ruleset.fullRackBonus, omitIfDefault = false)
        if (ruleset.minBagSizeForSwap != 7) writeUInt32(16, ruleset.minBagSizeForSwap)
        if (ruleset.matchClock.mode != MatchClockMode.NONE) {
            writeUInt32(17, ruleset.matchClock.mode.ordinal)
            writeUInt32(18, ruleset.matchClock.perTurnSeconds)
            writeUInt32(19, ruleset.matchClock.chessTotalSeconds)
            writeUInt32(20, ruleset.matchClock.overtimePolicy.ordinal)
            if (ruleset.matchClock.overtimePenaltyPerMinute != 10) {
                writeUInt32(34, ruleset.matchClock.overtimePenaltyPerMinute.coerceIn(0, 1_000), omitIfDefault = false)
            }
        }
        var flags = 0
        if (ruleset.freePlayHonorRules) flags = flags or FLAG_FREE_PLAY
        if (ruleset.overrideLock) flags = flags or FLAG_OVERRIDE_LOCK
        if (ruleset.allowReverseHorizontal) flags = flags or FLAG_REV_H
        if (ruleset.allowReverseVertical) flags = flags or FLAG_REV_V
        if (ruleset.hasOppositeDirections && ruleset.doubleBidirectionalWords) flags = flags or FLAG_BIDIR
        if (ruleset.hasOppositeDirections && ruleset.triplePalindromeWords) flags = flags or FLAG_PALINDROME
        if (ruleset.allowStealBlank) flags = flags or FLAG_STEAL_BLANK
        if (ruleset.mysteryBonusSquares) flags = flags or FLAG_MYSTERY_BONUS
        if (!ruleset.shiftyLineShiftsEnabled) flags = flags or FLAG_SHIFTY_NO_LINES
        if (ruleset.shiftyRingRotationEnabled) flags = flags or FLAG_SHIFTY_RING
        if (ruleset.shiftyRingCenterOnly) flags = flags or FLAG_SHIFTY_RING_CENTER
        writeUInt32(21, flags)
        writeUInt32(22, ruleset.challengePolicy.ordinal)
        for (w in ruleset.wordOverrides.addedWords.sorted()) {
            writeString(23, w)
        }
        for (w in ruleset.wordOverrides.bannedWords.sorted()) {
            writeString(24, w)
        }
        if (ruleset.handicapBlankDeficit > 0) {
            writeUInt32(25, ruleset.handicapBlankDeficit)
        }
        val defaultDensity = BonusDensityConfig()
        val density = ruleset.bonusLayout.density
        if (density != defaultDensity) {
            writeUInt32(27, (density.doubleLetterRatio * 1000.0).roundToInt().coerceIn(0, 1000), omitIfDefault = false)
            writeUInt32(28, (density.tripleLetterRatio * 1000.0).roundToInt().coerceIn(0, 1000), omitIfDefault = false)
            writeUInt32(29, (density.doubleWordRatio * 1000.0).roundToInt().coerceIn(0, 1000), omitIfDefault = false)
            writeUInt32(30, (density.tripleWordRatio * 1000.0).roundToInt().coerceIn(0, 1000), omitIfDefault = false)
        }
        ruleset.customTileDistribution?.specs?.filter { it.count > 0 }?.forEach { spec ->
            writeMessage(31) {
                if (!spec.isBlank) writeString(1, spec.symbol)
                writeUInt32(2, spec.count.coerceIn(1, 10_000), omitIfDefault = false)
                if (!spec.isBlank) writeUInt32(3, spec.points.coerceIn(0, 100), omitIfDefault = false)
                if (spec.isBlank) writeBool(4, true)
            }
        }
        if (ruleset.shiftyIntervalTurns in 2..12) {
            writeUInt32(32, ruleset.shiftyIntervalTurns)
        }
        // Older codes omit this and decode with the model default of 2.
        if (ruleset.scorelessTurnsMultiplier != 2) {
            writeUInt32(33, ruleset.scorelessTurnsMultiplier.coerceIn(1, MAX_SCORELESS_TURNS_MULTIPLIER), omitIfDefault = false)
        }
    }

    fun decodeProtoBytes(bytes: ByteArray, newId: String = UUID.randomUUID().toString()): Ruleset {
        val reader = ProtoWire.ProtoReader(bytes)
        var rawName = ""
        var w = 15
        var h = 15
        var wrapH = false
        var wrapV = false
        var bonusKind = BonusLayoutKind.SCALED_CLASSIC
        var geoPattern = GeometricPattern.RINGS
        var seed = 42L
        val customOverrides = LinkedHashMap<Coord, BonusSquareType>()
        val langs = ArrayList<String>()
        var keepDigraphsUnsplit = false
        var disableAutoScale = false
        var targetBag: Int? = null
        var rackSize = 7
        var fullRackBonus = 50
        var minSwap = 7
        var clockMode = MatchClockMode.NONE
        var perTurnSec = 90
        var chessTotalSec = 900
        var overtimePolicy = ChessOvertimePolicy.POINT_PENALTY_PER_MINUTE
        var overtimePenaltyPerMinute = 10
        var flags = 0
        var challengePolicy = ChallengePolicy.NONE
        val addedWords = LinkedHashSet<String>()
        val bannedWords = LinkedHashSet<String>()
        var handicapBlankDeficit = 0
        var densityDlMilli: Int? = null
        var densityTlMilli: Int? = null
        var densityDwMilli: Int? = null
        var densityTwMilli: Int? = null
        val customTileSpecs = ArrayList<TileSpec>()
        var shiftyIntervalTurns = 0
        var scorelessTurnsMultiplier = 2

        val bonusKinds = BonusLayoutKind.entries
        val geoPatterns = GeometricPattern.entries
        val bonusTypes = BonusSquareType.entries
        val clockModes = MatchClockMode.entries
        val overtimePolicies = ChessOvertimePolicy.entries
        val challengePolicies = ChallengePolicy.entries

        while (reader.hasRemaining()) {
            val tag = reader.readTag()
            val field = reader.fieldNumber(tag)
            val wire = reader.wireType(tag)
            when (field) {
                1 -> rawName = reader.readString()
                2 -> w = reader.readUInt32().coerceIn(4, 100)
                3 -> h = reader.readUInt32().coerceIn(4, 100)
                4 -> wrapH = reader.readBool()
                5 -> wrapV = reader.readBool()
                6 -> bonusKind = bonusKinds.getOrElse(reader.readUInt32()) { BonusLayoutKind.SCALED_CLASSIC }
                7 -> geoPattern = geoPatterns.getOrElse(reader.readUInt32()) { GeometricPattern.RINGS }
                8 -> seed = reader.readSInt64()
                9 -> {
                    val sub = reader.readSubMessage()
                    var cx = 0
                    var cy = 0
                    var bt = BonusSquareType.NONE
                    while (sub.hasRemaining()) {
                        val st = sub.readTag()
                        when (sub.fieldNumber(st)) {
                            1 -> cx = sub.readUInt32()
                            2 -> cy = sub.readUInt32()
                            3 -> bt = bonusTypes.getOrElse(sub.readUInt32()) { BonusSquareType.NONE }
                            else -> sub.skipField(sub.wireType(st))
                        }
                    }
                    customOverrides[Coord(cx, cy)] = bt
                }
                10 -> reader.readString().trim().takeIf { it.isNotEmpty() }?.let { langs += it }
                11 -> keepDigraphsUnsplit = reader.readBool()
                12 -> disableAutoScale = reader.readBool()
                13 -> targetBag = reader.readUInt32().coerceIn(12, 10_000)
                14 -> rackSize = reader.readUInt32().coerceIn(3, 12)
                // Bounded so a full-rack play can't overflow the Int score.
                15 -> fullRackBonus = reader.readUInt32().coerceIn(0, MAX_FULL_RACK_BONUS)
                16 -> minSwap = reader.readUInt32().coerceAtLeast(1)
                17 -> clockMode = clockModes.getOrElse(reader.readUInt32()) { MatchClockMode.NONE }
                18 -> perTurnSec = reader.readUInt32().coerceIn(15, 300)
                19 -> chessTotalSec = reader.readUInt32().coerceIn(60, 7200)
                20 -> overtimePolicy = overtimePolicies.getOrElse(reader.readUInt32()) { ChessOvertimePolicy.POINT_PENALTY_PER_MINUTE }
                21 -> flags = reader.readUInt32()
                22 -> challengePolicy = challengePolicies.getOrElse(reader.readUInt32()) { ChallengePolicy.NONE }
                23 -> reader.readString().trim().uppercase().takeIf { it.length >= 2 }?.let { addedWords += it }
                24 -> reader.readString().trim().uppercase().takeIf { it.length >= 2 }?.let { bannedWords += it }
                25 -> handicapBlankDeficit = reader.readUInt32().coerceAtLeast(0)
                26 -> {
                    val packed = reader.readBytes()
                    var i = 0
                    while (i + 2 < packed.size) {
                        val cx = packed[i].toInt() and 0xFF
                        val cy = packed[i + 1].toInt() and 0xFF
                        val bt = bonusTypes.getOrElse(packed[i + 2].toInt() and 0xFF) { BonusSquareType.NONE }
                        customOverrides[Coord(cx, cy)] = bt
                        i += 3
                    }
                }
                27 -> densityDlMilli = reader.readUInt32().coerceIn(0, 1000)
                28 -> densityTlMilli = reader.readUInt32().coerceIn(0, 1000)
                29 -> densityDwMilli = reader.readUInt32().coerceIn(0, 1000)
                30 -> densityTwMilli = reader.readUInt32().coerceIn(0, 1000)
                31 -> {
                    val sub = reader.readSubMessage()
                    var sym = ""
                    var cnt = 0
                    var pts = 0
                    var blank = false
                    while (sub.hasRemaining()) {
                        val st = sub.readTag()
                        when (sub.fieldNumber(st)) {
                            1 -> sym = sub.readString().trim().take(8)
                            2 -> cnt = sub.readUInt32().coerceIn(0, TileRatioPresets.MAX_TILE_COUNT)
                            3 -> pts = sub.readUInt32().coerceIn(0, TileRatioPresets.MAX_TILE_POINTS)
                            4 -> blank = sub.readBool()
                            else -> sub.skipField(sub.wireType(st))
                        }
                    }
                    if (cnt > 0) {
                        if (blank) {
                            customTileSpecs.add(TileSpec("", cnt, 0, isBlank = true))
                        } else if (sym.isNotEmpty()) {
                            customTileSpecs.add(TileSpec(sym, cnt, pts, isBlank = false))
                        }
                    }
                }
                32 -> {
                    val v = reader.readUInt32()
                    shiftyIntervalTurns = if (v in 2..12) v else 0
                }
                33 -> scorelessTurnsMultiplier = reader.readUInt32().coerceIn(1, MAX_SCORELESS_TURNS_MULTIPLIER)
                34 -> overtimePenaltyPerMinute = reader.readUInt32().coerceIn(0, 1_000)
                else -> reader.skipField(wire)
            }
        }

        val finalOverrides = customOverrides.filterKeys { it.x in 0 until w && it.y in 0 until h }
        val finalLangs = langs.ifEmpty { listOf("en") }
        val topology = BoardTopology(wrapHorizontal = wrapH, wrapVertical = wrapV)
        val allowRevH = (flags and FLAG_REV_H) != 0
        val allowRevV = (flags and FLAG_REV_V) != 0
        val hasOpp = allowRevH || allowRevV
        val cleanName = Ruleset.sanitizeName(rawName).ifBlank {
            Ruleset.autoGeneratedName(w, h, topology, bonusKind, finalLangs)
        }
        val autoScaleBag = !disableAutoScale
        val defaultDensity = BonusDensityConfig()
        val parsedDensity = if (densityDlMilli != null || densityTlMilli != null || densityDwMilli != null || densityTwMilli != null) {
            val dl = (densityDlMilli?.div(1000.0) ?: defaultDensity.doubleLetterRatio).coerceIn(0.0, 1.0)
            val tl = (densityTlMilli?.div(1000.0) ?: defaultDensity.tripleLetterRatio).coerceIn(0.0, 1.0)
            val dw = (densityDwMilli?.div(1000.0) ?: defaultDensity.doubleWordRatio).coerceIn(0.0, 1.0)
            val tw = (densityTwMilli?.div(1000.0) ?: defaultDensity.tripleWordRatio).coerceIn(0.0, 1.0)
            val sum = dl + tl + dw + tw
            if (sum <= 1.0) BonusDensityConfig(dl, tl, dw, tw)
            else {
                // Division can still leave the sum a rounding error above 1.0, which the model rejects;
                // take any excess off the largest ratio.
                val parts = doubleArrayOf(dl / sum, tl / sum, dw / sum, tw / sum)
                val excess = parts.sum() - 1.0
                if (excess > 0.0) {
                    val i = parts.indices.maxByOrNull { parts[it] }!!
                    parts[i] = (parts[i] - excess - 1e-12).coerceAtLeast(0.0)
                }
                BonusDensityConfig(parts[0], parts[1], parts[2], parts[3])
            }
        } else {
            defaultDensity
        }
        return Ruleset(
            id = newId,
            name = cleanName,
            boardWidth = w,
            boardHeight = h,
            topology = topology,
            bonusLayout = BonusLayoutSpec(
                kind = bonusKind,
                geometricPattern = geoPattern,
                density = parsedDensity,
                seed = seed,
                customOverrides = finalOverrides
            ),
            languageCodes = finalLangs,
            splitDigraphsInMixedLanguage = !keepDigraphsUnsplit,
            autoScaleTileBag = autoScaleBag,
            targetTileBagSize = if (autoScaleBag) null else targetBag,
            customTileDistribution = customTileSpecs
                .takeIf { list -> list.any { !it.isBlank && it.count > 0 } }
                ?.let { TileDistribution(it) },
            rackSize = rackSize,
            fullRackBonus = fullRackBonus,
            minBagSizeForSwap = minSwap,
            matchClock = MatchClockConfig(
                mode = clockMode,
                perTurnSeconds = perTurnSec,
                chessTotalSeconds = chessTotalSec,
                overtimePolicy = overtimePolicy,
                overtimePenaltyPerMinute = overtimePenaltyPerMinute
            ),
            wordOverrides = WordOverrideList(
                id = "imported-$newId",
                name = "Imported Overrides",
                addedWords = addedWords,
                bannedWords = bannedWords
            ),
            overrideLock = (flags and FLAG_OVERRIDE_LOCK) != 0,
            freePlayHonorRules = (flags and FLAG_FREE_PLAY) != 0,
            challengePolicy = challengePolicy,
            allowReverseHorizontal = allowRevH,
            allowReverseVertical = allowRevV,
            doubleBidirectionalWords = hasOpp && (flags and FLAG_BIDIR) != 0,
            triplePalindromeWords = hasOpp && (flags and FLAG_PALINDROME) != 0,
            allowStealBlank = (flags and FLAG_STEAL_BLANK) != 0,
            mysteryBonusSquares = (flags and FLAG_MYSTERY_BONUS) != 0,
            handicapBlankDeficit = handicapBlankDeficit,
            shiftyIntervalTurns = shiftyIntervalTurns,
            shiftyLineShiftsEnabled = (flags and FLAG_SHIFTY_NO_LINES) == 0,
            shiftyRingRotationEnabled = (flags and FLAG_SHIFTY_RING) != 0,
            shiftyRingCenterOnly = (flags and FLAG_SHIFTY_RING_CENTER) != 0,
            scorelessTurnsMultiplier = scorelessTurnsMultiplier
        )
    }

    fun decode(shareCode: String, newId: String = UUID.randomUUID().toString()): Ruleset {
        val trimmed = shareCode.trim()
        return when {
            trimmed.startsWith(PREFIX_V2) -> {
                val payload = trimmed.removePrefix(PREFIX_V2).replace("\\s+".toRegex(), "")
                val compressed = Base64.getUrlDecoder().decode(payload)
                val raw = inflateRaw(compressed)
                decodeProtoBytes(raw, newId)
            }
            trimmed.startsWith(PREFIX_V1) -> decodeLegacyV1(trimmed, newId)
            else -> throw IllegalArgumentException("Ruleset share code must start with $PREFIX_V2 or $PREFIX_V1")
        }
    }

    /** Legacy v1 encoder retained for cross-version compatibility testing. */
    internal fun encodeLegacyV1(ruleset: Ruleset): String {
        val sb = StringBuilder()
        fun add(k: String, v: String) {
            sb.append(k).append('=').append(escapeValue(v)).append('\n')
        }
        add("n", Ruleset.sanitizeName(ruleset.name))
        add("w", ruleset.boardWidth.toString())
        add("h", ruleset.boardHeight.toString())
        add("t", "${if (ruleset.topology.wrapHorizontal) 1 else 0}${if (ruleset.topology.wrapVertical) 1 else 0}")
        add("bk", ruleset.bonusLayout.kind.ordinal.toString())
        if (ruleset.bonusLayout.kind == BonusLayoutKind.REPEATING_GEOMETRIC) {
            add("gp", ruleset.bonusLayout.geometricPattern.ordinal.toString())
        }
        if (ruleset.bonusLayout.seed != 42L) {
            add("sd", ruleset.bonusLayout.seed.toString())
        }
        if (ruleset.bonusLayout.customOverrides.isNotEmpty()) {
            val encodedOverrides = ruleset.bonusLayout.customOverrides.entries
                .sortedWith(compareBy<Map.Entry<Coord, BonusSquareType>> { it.key.y }.thenBy { it.key.x })
                .joinToString(";") { (c, b) -> "${c.x},${c.y}:${b.ordinal}" }
            add("co", encodedOverrides)
        }
        add("lg", ruleset.languageCodes.joinToString(","))
        if (!ruleset.splitDigraphsInMixedLanguage) add("sdg", "0")
        if (!ruleset.autoScaleTileBag) {
            add("asb", "0")
            ruleset.targetTileBagSize?.let { add("tbg", it.toString()) }
        }
        if (ruleset.rackSize != 7) add("rs", ruleset.rackSize.toString())
        if (ruleset.fullRackBonus != 50) add("frb", ruleset.fullRackBonus.toString())
        if (ruleset.minBagSizeForSwap != 7) add("msb", ruleset.minBagSizeForSwap.toString())
        if (ruleset.matchClock.mode != MatchClockMode.NONE) {
            add("cm", ruleset.matchClock.mode.ordinal.toString())
            add("pts", ruleset.matchClock.perTurnSeconds.toString())
            add("cts", ruleset.matchClock.chessTotalSeconds.toString())
            add("op", ruleset.matchClock.overtimePolicy.ordinal.toString())
        }
        if (ruleset.freePlayHonorRules) add("fp", "1")
        if (ruleset.overrideLock) add("ol", "1")
        if (ruleset.challengePolicy != ChallengePolicy.NONE) {
            add("cp", ruleset.challengePolicy.ordinal.toString())
        }
        if (ruleset.allowReverseHorizontal) add("rl", "1")
        if (ruleset.allowReverseVertical) add("ru", "1")
        if (ruleset.hasOppositeDirections && ruleset.doubleBidirectionalWords) add("bd", "1")
        if (ruleset.hasOppositeDirections && ruleset.triplePalindromeWords) add("pt", "1")
        if (ruleset.allowStealBlank) add("sb", "1")
        if (ruleset.mysteryBonusSquares) add("mb", "1")
        if (ruleset.shiftyIntervalTurns in 2..12) add("sh", ruleset.shiftyIntervalTurns.toString())
        if (ruleset.wordOverrides.addedWords.isNotEmpty()) {
            add("aw", ruleset.wordOverrides.addedWords.sorted().joinToString(","))
        }
        if (ruleset.wordOverrides.bannedWords.isNotEmpty()) {
            add("bw", ruleset.wordOverrides.bannedWords.sorted().joinToString(","))
        }

        val raw = sb.toString().toByteArray(StandardCharsets.UTF_8)
        val compressed = deflateRaw(raw)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(compressed)
        return PREFIX_V1 + encoded
    }

    private fun decodeLegacyV1(trimmed: String, newId: String): Ruleset {
        val payload = trimmed.removePrefix(PREFIX_V1).replace("\\s+".toRegex(), "")
        val compressed = Base64.getUrlDecoder().decode(payload)
        val raw = inflateRaw(compressed)
        val text = String(raw, StandardCharsets.UTF_8)

        val kv = LinkedHashMap<String, String>()
        for (line in text.split('\n')) {
            if (line.isEmpty()) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            kv[line.substring(0, eq)] = unescapeValue(line.substring(eq + 1))
        }

        val w = (kv["w"]?.toIntOrNull() ?: 15).coerceIn(4, 100)
        val h = (kv["h"]?.toIntOrNull() ?: 15).coerceIn(4, 100)
        val topoStr = kv["t"] ?: "00"
        val wrapH = topoStr.getOrNull(0) == '1'
        val wrapV = topoStr.getOrNull(1) == '1'
        val topology = BoardTopology(wrapHorizontal = wrapH, wrapVertical = wrapV)

        val bonusKinds = BonusLayoutKind.entries
        val bonusKind = kv["bk"]?.toIntOrNull()?.let { bonusKinds.getOrNull(it) } ?: BonusLayoutKind.SCALED_CLASSIC
        val geoPatterns = GeometricPattern.entries
        val geoPattern = kv["gp"]?.toIntOrNull()?.let { geoPatterns.getOrNull(it) } ?: GeometricPattern.RINGS
        val seed = kv["sd"]?.toLongOrNull() ?: 42L

        val bonusTypes = BonusSquareType.entries
        val customOverrides = LinkedHashMap<Coord, BonusSquareType>()
        kv["co"]?.takeIf { it.isNotBlank() }?.split(';')?.forEach { entry ->
            val parts = entry.split(':')
            if (parts.size == 2) {
                val xy = parts[0].split(',')
                val x = xy.getOrNull(0)?.toIntOrNull()
                val y = xy.getOrNull(1)?.toIntOrNull()
                val bt = parts[1].toIntOrNull()?.let { bonusTypes.getOrNull(it) }
                if (x != null && y != null && bt != null && x in 0 until w && y in 0 until h) {
                    customOverrides[Coord(x, y)] = bt
                }
            }
        }

        val langs = kv["lg"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.ifEmpty { listOf("en") } ?: listOf("en")
        val splitDigraphs = kv["sdg"] != "0"
        val autoScaleBag = kv["asb"] != "0"
        val targetBag = if (autoScaleBag) null else kv["tbg"]?.toIntOrNull()?.coerceIn(12, 10_000)
        val rackSize = (kv["rs"]?.toIntOrNull() ?: 7).coerceIn(3, 12)
        // Same bound as the protobuf format, so every decode path agrees on the bonus.
        val fullRackBonus = (kv["frb"]?.toIntOrNull() ?: 50).coerceIn(0, MAX_FULL_RACK_BONUS)
        val minSwap = (kv["msb"]?.toIntOrNull() ?: 7).coerceAtLeast(1)

        val clockModes = MatchClockMode.entries
        val clockMode = kv["cm"]?.toIntOrNull()?.let { clockModes.getOrNull(it) } ?: MatchClockMode.NONE
        val perTurnSec = (kv["pts"]?.toIntOrNull() ?: 90).coerceIn(15, 300)
        val chessTotalSec = (kv["cts"]?.toIntOrNull() ?: 900).coerceIn(60, 7200)
        val overtimePolicies = ChessOvertimePolicy.entries
        val overtimePolicy = kv["op"]?.toIntOrNull()?.let { overtimePolicies.getOrNull(it) } ?: ChessOvertimePolicy.POINT_PENALTY_PER_MINUTE

        val freePlay = kv["fp"] == "1"
        val overrideLock = kv["ol"] == "1"
        val challengePolicies = ChallengePolicy.entries
        val challengePolicy = kv["cp"]?.toIntOrNull()?.let { challengePolicies.getOrNull(it) } ?: ChallengePolicy.NONE
        val allowReverseH = kv["rl"] == "1"
        val allowReverseV = kv["ru"] == "1"
        val hasOppositeDirs = allowReverseH || allowReverseV
        val doubleBidirectional = hasOppositeDirs && kv["bd"] == "1"
        val triplePalindrome = hasOppositeDirs && kv["pt"] == "1"
        val allowStealBlank = kv["sb"] == "1"
        val mysteryBonuses = kv["mb"] == "1"
        val shiftyInterval = kv["sh"]?.toIntOrNull()?.takeIf { it in 2..12 } ?: 0
        val addedWords = kv["aw"]?.split(',')?.map { it.trim().uppercase() }?.filter { it.length >= 2 }?.toSet().orEmpty()
        val bannedWords = kv["bw"]?.split(',')?.map { it.trim().uppercase() }?.filter { it.length >= 2 }?.toSet().orEmpty()

        val rawName = kv["n"].orEmpty()
        val cleanName = Ruleset.sanitizeName(rawName).ifBlank {
            Ruleset.autoGeneratedName(w, h, topology, bonusKind, langs)
        }

        return Ruleset(
            id = newId,
            name = cleanName,
            boardWidth = w,
            boardHeight = h,
            topology = topology,
            bonusLayout = BonusLayoutSpec(
                kind = bonusKind,
                geometricPattern = geoPattern,
                seed = seed,
                customOverrides = customOverrides
            ),
            languageCodes = langs,
            splitDigraphsInMixedLanguage = splitDigraphs,
            autoScaleTileBag = autoScaleBag,
            targetTileBagSize = targetBag,
            rackSize = rackSize,
            fullRackBonus = fullRackBonus,
            minBagSizeForSwap = minSwap,
            matchClock = MatchClockConfig(
                mode = clockMode,
                perTurnSeconds = perTurnSec,
                chessTotalSeconds = chessTotalSec,
                overtimePolicy = overtimePolicy
            ),
            wordOverrides = WordOverrideList(
                id = "imported-$newId",
                name = "Imported Overrides",
                addedWords = addedWords,
                bannedWords = bannedWords
            ),
            overrideLock = overrideLock,
            freePlayHonorRules = freePlay,
            challengePolicy = challengePolicy,
            allowReverseHorizontal = allowReverseH,
            allowReverseVertical = allowReverseV,
            doubleBidirectionalWords = doubleBidirectional,
            triplePalindromeWords = triplePalindrome,
            allowStealBlank = allowStealBlank,
            mysteryBonusSquares = mysteryBonuses,
            shiftyIntervalTurns = shiftyInterval
        )
    }

    private fun escapeValue(s: String): String =
        s.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "")

    private fun unescapeValue(s: String): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    'n' -> out.append('\n')
                    '\\' -> out.append('\\')
                    else -> out.append(s[i + 1])
                }
                i += 2
            } else {
                out.append(ch)
                i++
            }
        }
        return out.toString()
    }

    private fun deflateRaw(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(input.size)
            val buf = ByteArray(1024)
            while (!deflater.finished()) {
                val count = deflater.deflate(buf)
                if (count > 0) out.write(buf, 0, count)
            }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflateRaw(input: ByteArray): ByteArray {
        val inflater = Inflater(true)
        try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            var total = 0
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count > 0) {
                    total += count
                    require(total <= MAX_DECOMPRESSED_BYTES) { "Ruleset share code exceeds size limit" }
                    out.write(buf, 0, count)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                } else {
                    break
                }
            }
            require(inflater.finished()) { "Incomplete or malformed ruleset payload" }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }
}
