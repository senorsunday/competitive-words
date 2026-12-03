package com.competitivewords.core.util

import com.competitivewords.core.model.*
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Pure-Kotlin, zero-dependency compact share-code codec for [Ruleset] export/import and QR sharing (Issue #19).
 *
 * Wire format: `CW1:<base64url(raw-deflate(utf8-key-value-lines))>`
 * Typical custom rulesets compress to ~55–95 characters, fitting easily into a Version 4–6 QR code.
 */
object RulesetCodec {

    private const val PREFIX = "CW1:"
    private const val MAX_DECOMPRESSED_BYTES = 128 * 1024

    fun encode(ruleset: Ruleset): String {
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
        if (ruleset.wordOverrides.addedWords.isNotEmpty()) {
            add("aw", ruleset.wordOverrides.addedWords.sorted().joinToString(","))
        }
        if (ruleset.wordOverrides.bannedWords.isNotEmpty()) {
            add("bw", ruleset.wordOverrides.bannedWords.sorted().joinToString(","))
        }

        val raw = sb.toString().toByteArray(StandardCharsets.UTF_8)
        val compressed = deflateRaw(raw)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(compressed)
        return PREFIX + encoded
    }

    fun decode(shareCode: String, newId: String = UUID.randomUUID().toString()): Ruleset {
        val trimmed = shareCode.trim()
        require(trimmed.startsWith(PREFIX)) { "Ruleset share code must start with $PREFIX" }
        val payload = trimmed.removePrefix(PREFIX).replace("\\s+".toRegex(), "")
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

        val bonusKinds = BonusLayoutKind.values()
        val bonusKind = kv["bk"]?.toIntOrNull()?.let { bonusKinds.getOrNull(it) } ?: BonusLayoutKind.SCALED_CLASSIC
        val geoPatterns = GeometricPattern.values()
        val geoPattern = kv["gp"]?.toIntOrNull()?.let { geoPatterns.getOrNull(it) } ?: GeometricPattern.RINGS
        val seed = kv["sd"]?.toLongOrNull() ?: 42L

        val bonusTypes = BonusSquareType.values()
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
        val fullRackBonus = (kv["frb"]?.toIntOrNull() ?: 50).coerceAtLeast(0)
        val minSwap = (kv["msb"]?.toIntOrNull() ?: 7).coerceAtLeast(1)

        val clockModes = MatchClockMode.values()
        val clockMode = kv["cm"]?.toIntOrNull()?.let { clockModes.getOrNull(it) } ?: MatchClockMode.NONE
        val perTurnSec = (kv["pts"]?.toIntOrNull() ?: 90).coerceIn(15, 300)
        val chessTotalSec = (kv["cts"]?.toIntOrNull() ?: 900).coerceIn(60, 7200)
        val overtimePolicies = ChessOvertimePolicy.values()
        val overtimePolicy = kv["op"]?.toIntOrNull()?.let { overtimePolicies.getOrNull(it) } ?: ChessOvertimePolicy.POINT_PENALTY_PER_MINUTE

        val freePlay = kv["fp"] == "1"
        val overrideLock = kv["ol"] == "1"
        val challengePolicies = ChallengePolicy.values()
        val challengePolicy = kv["cp"]?.toIntOrNull()?.let { challengePolicies.getOrNull(it) } ?: ChallengePolicy.NONE
        val allowReverseH = kv["rl"] == "1"
        val allowReverseV = kv["ru"] == "1"
        val hasOppositeDirs = allowReverseH || allowReverseV
        val doubleBidirectional = hasOppositeDirs && kv["bd"] == "1"
        val triplePalindrome = hasOppositeDirs && kv["pt"] == "1"
        val allowStealBlank = kv["sb"] == "1"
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
            allowStealBlank = allowStealBlank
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
                if (count == 0 && inflater.needsInput()) break
                if (count > 0) {
                    total += count
                    require(total <= MAX_DECOMPRESSED_BYTES) { "Ruleset share code exceeds size limit" }
                    out.write(buf, 0, count)
                }
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }
}
