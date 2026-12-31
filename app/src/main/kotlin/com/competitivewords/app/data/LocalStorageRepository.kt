package com.competitivewords.app.data

import android.content.Context
import com.competitivewords.core.crypto.BackupKeyCipher
import com.competitivewords.app.network.NetworkSettings
import com.competitivewords.app.network.WireCodec
import com.competitivewords.app.ui.theme.AccessibilitySettings
import com.competitivewords.app.ui.theme.BoardTheme
import com.competitivewords.app.ui.theme.ColorVisionPalette
import com.competitivewords.app.ui.theme.ReadingFont
import com.competitivewords.app.ui.theme.ThemePreference
import com.competitivewords.app.ui.theme.TileTheme
import com.competitivewords.core.ai.MatchCoach
import com.competitivewords.core.crypto.Ed25519
import com.competitivewords.core.crypto.hexToBytesOrNull
import com.competitivewords.core.crypto.toHex
import com.competitivewords.core.engine.AchievementEngine
import com.competitivewords.core.engine.AchievementId
import com.competitivewords.core.engine.AchievementStatsSnapshot
import com.competitivewords.core.engine.AiLadderProgress
import com.competitivewords.core.engine.DuplicateMatchEngine
import com.competitivewords.core.engine.MatchStandings
import com.competitivewords.core.engine.PlayerAnalyticsEngine
import com.competitivewords.core.engine.ThemeModeEngine
import com.competitivewords.core.engine.WordBankEntry
import com.competitivewords.core.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class MatchHistoryEntry(
    val matchId: String,
    val rulesetName: String,
    val boardSizeLabel: String,
    val topologyLabel: String,
    val completedEpochMs: Long,
    val playerNamesBySeat: Map<Int, String>,
    val playerIdsBySeat: Map<Int, String>,
    val finalScores: Map<Int, Int>,
    val highestWord: String,
    val highestWordScore: Int,
    val totalTurns: Int,
    val endReason: String,
    val finalBoard: Board? = null,
    val turnSummaries: List<String> = emptyList(),
    val playTurnRecords: List<TurnRecord> = emptyList(),
    val rackSize: Int = 7,
    val fullRackBonus: Int = 50,
    val initialBagTiles: List<Tile> = emptyList(),
    val rulesetSnapshot: Ruleset? = null,
    val seatsSnapshot: List<PlayerSeat> = emptyList(),
    val isReplay: Boolean = false,
    val usedHints: Boolean = false,
    val missedPlays: List<MatchCoach.MissedPlayHighlight> = emptyList(),
    val isFavorite: Boolean = false,
    val cloudRoomId: String? = null,
    val eloFrozen: Boolean = false,
    /** Played live between phones with the shared encrypted tile bag, so nobody could see another's tiles. */
    val cheatProof: Boolean = false,
    val shiftHistory: List<ExecutedBoardShift> = emptyList(),
    /**
     * Passes, swaps and resignations, kept for exports that promise a complete turn log.
     * Null for entries saved before these were kept: their exports are labelled plays-only.
     */
    val nonPlayTurnRecords: List<TurnRecord>? = null,
    /** Clock penalties and other score changes with no turn record, so replay frames show them. */
    val scoreAdjustments: List<ScoreAdjustmentRecord> = emptyList(),
    /** Tiles removed mid-match (bomb blasts), so earlier replay frames still show them. */
    val removedTiles: List<RemovedTileRecord> = emptyList(),
    /** Seats that resigned or ran out of time, so they can't be counted as winners. */
    val resignedSeats: Set<Int> = nonPlayTurnRecords.orEmpty()
        .filter { it.action is TurnAction.Resign }.map { it.seatIndex }.toSet(),
    /** Co-op games are won or lost by everyone together, whoever scored more; null when players competed. */
    val teamWon: Boolean? = null,
    /** This phone's own player took a hint; [usedHints] is true whoever at the phone asked for one. */
    val ownerUsedHints: Boolean = usedHints
) {
    /** Seats that finished first; more than one when tied. */
    val winningSeats: Set<Int>
        get() = when (teamWon) {
            null -> MatchStandings.winningSeats(finalScores, resignedSeats)
            true -> finalScores.keys - resignedSeats
            false -> emptySet()
        }

    /** The players shared one goal, so nobody here was an opponent. */
    val isCoop: Boolean
        get() = teamWon != null || rulesetName.startsWith("Growing Board (Co-op")

    /**
     * The highest-scoring word [seat] played, and its score. A match restored without its turns no longer
     * says who played what, so its best word counts for everyone who was in it.
     */
    fun bestWordOf(seat: Int): Pair<String, Int>? {
        if (playTurnRecords.isEmpty()) return (highestWord to highestWordScore).takeIf { highestWordScore > 0 }
        return playTurnRecords.filter { it.seatIndex == seat }
            .flatMap { it.formedWords }
            .maxByOrNull { it.score }
            ?.let { it.word to it.score }
    }

    /**
     * Whether the match may change the Elo rating as far as cheating goes: against other people only a
     * [cheatProof] match counts, including for matches saved before that was recorded.
     */
    val isFairForElo: Boolean
        get() = cheatProof || playerIdsBySeat.values.count { !COMPUTER_PLAYER_ID.containsMatchIn(it) } <= 1

    private companion object {
        /** Every mode names its computer players this way: ai-tier-5, daily-ai-..., gb-ai-1, ffa-bot-1. */
        val COMPUTER_PLAYER_ID = Regex("(^|-)(ai|bot)-")
    }

    /** True when [exportTurnRecords] is the complete turn log, not just the word plays. */
    val hasCompleteTurnLog: Boolean
        get() = nonPlayTurnRecords != null

    /** Every saved turn in order: plays plus passes, swaps and resignations when they were kept. */
    fun exportTurnRecords(): List<TurnRecord> =
        (playTurnRecords + nonPlayTurnRecords.orEmpty()).sortedBy { it.turnNumber }

    val canReplaySameTiles: Boolean
        get() = rulesetSnapshot != null && seatsSnapshot.isNotEmpty() && initialBagTiles.isNotEmpty()
}

data class ActiveMatchSnapshot(
    val state: MatchState,
    val remainingBagTiles: List<Tile>,
    val savedEpochMs: Long = System.currentTimeMillis(),
    val initialBagTiles: List<Tile> = emptyList(),
    val isReplay: Boolean = false,
    val usedHints: Boolean = false,
    val connectionModeName: String = "PASS_AND_PLAY",
    val dailyIsoDate: String? = null,
    val localRemoteSeatIndex: Int? = null
) {
    fun hasHumanOpponent(localPlayerId: String): Boolean =
        state.seats.any { it.kind == PlayerKind.HUMAN && it.playerId != localPlayerId }

    fun isLocalPlayersTurn(localPlayerId: String): Boolean =
        state.seats.getOrNull(state.activeSeatIndex)?.playerId == localPlayerId

    fun opponentNames(localPlayerId: String): List<String> =
        state.seats.filter { it.playerId != localPlayerId }.map { it.displayName }
}

data class QuickPlaySettings(
    val rulesetId: String = Ruleset.CLASSIC_ID,
    val languageCode: String = "",
    val aiTier: Int = 5,
    val aiStyle: AiStyle = AiStyle.BALANCED,
    val opponentCount: Int = 1,
    val boardSizeOverride: Int = 0, // 0 = ruleset default
    val clockModeOverride: MatchClockMode? = null, // null = ruleset default
    val clockSecondsOverride: Int = 0
) {
    val isCustomized: Boolean
        get() = this != QuickPlaySettings()
}

data class PlayerStatsSummary(
    val matchesPlayed: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val highestScoringWord: String = "—",
    val highestWordScore: Int = 0,
    val averageScore: Int = 0,
    val headToHeadWinsByPeerId: Map<String, Pair<Int, Int>> = emptyMap() // peerId -> (wins, losses)
)

data class DailyChallengeProgress(
    val lastCompletedDate: String? = null,
    val completedDates: Set<String> = emptySet(),
    val bestDailyScore: Int = 0,
    val solitaireBestScore: Int = 0,
    val puzzleStarsByDate: Map<String, Int> = emptyMap(),
    val puzzleBestScoreByDate: Map<String, Int> = emptyMap(),
    val blitzBestScore: Int = 0,
    val gridlockStarsByDate: Map<String, Int> = emptyMap(),
    val gridlockBestScoreByDate: Map<String, Int> = emptyMap(),
    val gridlockBestWordsByDate: Map<String, Int> = emptyMap(),
    val bridgeStarsByDate: Map<String, Int> = emptyMap(),
    val bridgeBestScoreByDate: Map<String, Int> = emptyMap(),
    val boardClearStarsByDate: Map<String, Int> = emptyMap(),
    val boardClearBestScoreByDate: Map<String, Int> = emptyMap(),
    val clearBagBestTurns: Int = 0,
    val clearBagBestScore: Int = 0,
    /** Daily Matches finished only with hints: shown as done, but not counted for achievements. */
    val hintedDates: Set<String> = emptySet(),
    /** Best Solitaire score without hints, the one achievements go by. */
    val solitaireBestHintFreeScore: Int = solitaireBestScore,
    /** One-Move Puzzles that got their three stars only on a retry, once the best play had been shown. */
    val puzzleRetriedDates: Set<String> = emptySet()
) {
    val totalCompleted: Int get() = completedDates.size
    val totalCompletedHintFree: Int get() = completedDates.count { it !in hintedDates }
    fun isDateCompleted(isoDate: String): Boolean = isoDate in completedDates || lastCompletedDate == isoDate
    /** Three stars on the first play, the ones achievements go by. */
    val firstTryThreeStarPuzzles: Int get() = puzzleStarsByDate.count { it.value >= 3 && it.key !in puzzleRetriedDates }
    val totalPuzzlesSolved: Int get() = puzzleStarsByDate.count { it.value > 0 }
    fun puzzleStarsFor(isoDate: String): Int = puzzleStarsByDate[isoDate] ?: 0
    fun puzzleBestScoreFor(isoDate: String): Int = puzzleBestScoreByDate[isoDate] ?: 0
    val totalGridlocksSolved: Int get() = gridlockBestScoreByDate.count { it.value > 0 }
    fun gridlockStarsFor(isoDate: String): Int = gridlockStarsByDate[isoDate] ?: 0
    fun gridlockBestScoreFor(isoDate: String): Int = gridlockBestScoreByDate[isoDate] ?: 0
    fun gridlockBestWordsFor(isoDate: String): Int = gridlockBestWordsByDate[isoDate] ?: 0
    fun bridgeStarsFor(isoDate: String): Int = bridgeStarsByDate[isoDate] ?: 0
    fun bridgeBestScoreFor(isoDate: String): Int = bridgeBestScoreByDate[isoDate] ?: 0
    fun boardClearStarsFor(isoDate: String): Int = boardClearStarsByDate[isoDate] ?: 0
    fun boardClearBestScoreFor(isoDate: String): Int = boardClearBestScoreByDate[isoDate] ?: 0
}

data class GrowingBoardStatsSummary(
    val gamesPlayed: Int = 0,
    val bestBoardSize: Int = 0,
    val bestStageReached: Int = 0,
    val bestSoloScore: Int = 0,
    val bestCoopScore: Int = 0,
    val bestCompetitiveScore: Int = 0,
    val bestHardDecayBoardSize: Int = 0
) {
    val hasAnyRecord: Boolean
        get() = gamesPlayed > 0 || bestBoardSize > 0 || bestSoloScore > 0 ||
            bestCoopScore > 0 || bestCompetitiveScore > 0 || bestHardDecayBoardSize > 0
}

/** The backup's private key is passphrase-protected and no passphrase was given. */
class BackupPassphraseRequiredException : IllegalStateException("This backup needs its passphrase")

/**
 * Atomic file-backed local persistence for Player Profile (Ed25519 keypair),
 * saved Rulesets, reusable Word Override Lists, multi-slot paused Matches, Match History,
 * local competitive stats, Quick Play defaults, Word Bank, Duplicate Mode stats, Onboarding state,
 * and WebRTC Signaling/STUN/TURN NetworkSettings.
 */
class LocalStorageRepository(
    private val rootDir: File,
    private val secretsDir: File = File(rootDir, ".cw_secrets")
) {

    constructor(context: Context) : this(
        File(context.applicationContext.filesDir, "competitive_words"),
        File(context.applicationContext.filesDir, "cw_secrets")
    )

    init {
        rootDir.mkdirs()
        secretsDir.mkdirs()
        restrictToOwner(secretsDir, isDir = true)
    }

    fun storageRootDir(): File = rootDir

    private val secretsFile = File(secretsDir, "device_secrets.enc")
    private val profileFile = File(rootDir, "player_profile.json")
    private val rulesetsFile = File(rootDir, "rulesets.json")
    private val overridesFile = File(rootDir, "override_lists.json")
    private val historyFile = File(rootDir, "match_history.json")
    private val activeMatchesDir = File(rootDir, "active_matches")
    private val legacyActiveMatchFile = File(rootDir, "active_match.json")
    private val quickPlayFile = File(rootDir, "quick_play_settings.json")
    private val networkFile = File(rootDir, "network_settings.json")
    private val dailyProgressFile = File(rootDir, "daily_progress.json")
    private val achievementsFile = File(rootDir, "achievements.json")
    private val wordBankFile = File(rootDir, "word_bank.json")
    private val duplicateStatsFile = File(rootDir, "duplicate_stats.json")
    private val onboardingFile = File(rootDir, "onboarding.json")
    private val pinnedRulesetsFile = File(rootDir, "pinned_rulesets.json")
    private val growingBoardStatsFile = File(rootDir, "growing_board_stats.json")
    private val itemModeProgressFile = File(rootDir, "item_mode_progress.json")
    private val customThemesFile = File(rootDir, "custom_theme_dictionaries.json")

    private fun restrictToOwner(file: File, isDir: Boolean) {
        try {
            file.setReadable(false, false)
            file.setWritable(false, false)
            file.setExecutable(false, false)
            file.setReadable(true, true)
            file.setWritable(true, true)
            if (isDir) file.setExecutable(true, true)
        } catch (_: Throwable) {}
    }

    private fun readBoundedText(file: File, maxBytes: Long = MAX_JSON_FILE_BYTES): String {
        require(file.length() <= maxBytes) { "File ${file.name} exceeds $maxBytes byte limit" }
        return file.readText()
    }

    private sealed class SecretsLoadResult {
        object Missing : SecretsLoadResult()
        data class Loaded(val json: JSONObject) : SecretsLoadResult()
        data class Failed(val reason: String, val cause: Throwable? = null) : SecretsLoadResult()
    }

    private fun loadSecretsResult(): SecretsLoadResult {
        if (!secretsFile.exists()) return SecretsLoadResult.Missing
        return try {
            val encrypted = readBoundedText(secretsFile, MAX_SMALL_FILE_BYTES).trim()
            if (encrypted.isEmpty()) return SecretsLoadResult.Missing
            val plain = SecretStorageCipher.decrypt(encrypted)
                ?: return SecretsLoadResult.Failed("Unable to decrypt device_secrets.enc")
            SecretsLoadResult.Loaded(JSONObject(plain))
        } catch (t: Throwable) {
            SecretsLoadResult.Failed(t.message ?: t.javaClass.simpleName, t)
        }
    }

    private fun saveSecretsJson(obj: JSONObject) {
        val encrypted = SecretStorageCipher.encrypt(obj.toString())
        writeAtomic(secretsFile, encrypted, ownerOnly = true)
    }

    private fun deriveAuthoritativePublicKeyHex(privateKeyHex: String, fallbackPublicKeyHex: String): String {
        val seed = hexToBytesOrNull(privateKeyHex.trim()) ?: return fallbackPublicKeyHex
        if (seed.size != 32) return fallbackPublicKeyHex
        return try {
            Ed25519.derivePublicKey(seed).toHex()
        } catch (_: Throwable) {
            fallbackPublicKeyHex
        } finally {
            seed.fill(0)
        }
    }

    private fun writeProfileJsonOnly(profile: PlayerProfile) {
        val o = JSONObject().apply {
            put("displayName", profile.displayName)
            put("avatarColorHex", profile.avatarColorHex)
            put("publicKeyHex", profile.publicKeyHex)
        }
        writeAtomic(profileFile, o.toString(2), ownerOnly = true)
    }

    fun loadOrCreateProfile(defaultName: String = "Player"): PlayerProfile {
        val secretsRes = loadSecretsResult()
        val secretJson = (secretsRes as? SecretsLoadResult.Loaded)?.json
        val secretPriv = secretJson?.optString(SECRET_PROFILE_PRIV_KEY, "").orEmpty()
        val secretPub = secretJson?.optString("publicKeyHex", "").orEmpty()

        if (profileFile.exists()) {
            try {
                val o = JSONObject(readBoundedText(profileFile, MAX_SMALL_FILE_BYTES))
                val filePublicKey = o.optString("publicKeyHex", "")
                val legacyPriv = o.optString("privateKeyHex", "")
                val displayName = o.optString("displayName", defaultName.ifBlank { "Player" })
                val avatarColorHex = o.optLong("avatarColorHex", 0xFF2E7D32L)
                if (secretPriv.isNotBlank()) {
                    val authoritativePub = deriveAuthoritativePublicKeyHex(
                        secretPriv,
                        secretPub.ifBlank { filePublicKey }
                    )
                    val loaded = PlayerProfile(
                        displayName = displayName,
                        avatarColorHex = avatarColorHex,
                        publicKeyHex = authoritativePub,
                        privateKeyHex = secretPriv
                    )
                    if ((filePublicKey != authoritativePub || legacyPriv.isNotBlank()) && secretsRes !is SecretsLoadResult.Failed) {
                        try { saveProfile(loaded) } catch (_: Throwable) {}
                    }
                    return loaded
                }
                if (legacyPriv.isNotBlank()) {
                    val authoritativePub = deriveAuthoritativePublicKeyHex(legacyPriv, filePublicKey)
                    val migrated = PlayerProfile(
                        displayName = displayName.ifBlank { "Player" },
                        avatarColorHex = avatarColorHex,
                        publicKeyHex = authoritativePub,
                        privateKeyHex = legacyPriv
                    )
                    if (secretsRes !is SecretsLoadResult.Failed) {
                        try { saveProfile(migrated) } catch (_: Throwable) {}
                    }
                    return migrated
                }
                // Restored from backup without device_secrets.enc: preserve displayName & avatar with a fresh keypair
                if (secretsRes !is SecretsLoadResult.Failed) {
                    val regenerated = Ed25519.createProfile(displayName.ifBlank { "Player" }, avatarColorHex)
                    saveProfile(regenerated)
                    return regenerated
                }
            } catch (_: Throwable) {}
        }
        if (secretPriv.isNotBlank()) {
            val authoritativePub = deriveAuthoritativePublicKeyHex(secretPriv, secretPub)
            val recovered = PlayerProfile(
                displayName = defaultName.ifBlank { "Player" },
                avatarColorHex = 0xFF2E7D32L,
                publicKeyHex = authoritativePub,
                privateKeyHex = secretPriv
            )
            try { writeProfileJsonOnly(recovered) } catch (_: Throwable) {}
            return recovered
        }
        val created = Ed25519.createProfile(defaultName.ifBlank { "Player" })
        if (secretsRes !is SecretsLoadResult.Failed) {
            saveProfile(created)
        }
        return created
    }

    /**
     * Serializes the writers of the encrypted secrets and the files that go with them (profile, network
     * settings) with a backup restore, so a restore's rollback can't undo a save made while it ran.
     */
    private val settingsWriteLock = Any()

    fun saveProfile(profile: PlayerProfile): Unit = synchronized(settingsWriteLock) {
        val authoritativePub = deriveAuthoritativePublicKeyHex(profile.privateKeyHex, profile.publicKeyHex)
        val normalized = if (authoritativePub == profile.publicKeyHex) profile else profile.copy(publicKeyHex = authoritativePub)
        val secretsRes = loadSecretsResult()
        if (secretsRes is SecretsLoadResult.Failed) {
            throw IllegalStateException("Refusing to overwrite unreadable encrypted secrets: ${secretsRes.reason}", secretsRes.cause)
        }
        val secrets = (secretsRes as? SecretsLoadResult.Loaded)?.json ?: JSONObject()
        secrets.put(SECRET_PROFILE_PRIV_KEY, normalized.privateKeyHex)
        secrets.put("publicKeyHex", normalized.publicKeyHex)
        // Commit encrypted keypair FIRST before updating backup-eligible player_profile.json
        saveSecretsJson(secrets)
        writeProfileJsonOnly(normalized)
    }

    fun loadRulesets(): List<Ruleset> {
        val classic = Ruleset.classic()
        if (!rulesetsFile.exists()) return listOf(classic)
        return runCatching {
            val arr = JSONArray(rulesetsFile.readText())
            val custom = (0 until arr.length())
                .map { WireCodec.decodeRuleset(arr.getJSONObject(it)) }
                .filterNot { it.isBuiltIn }
            listOf(classic) + custom
        }.getOrDefault(listOf(classic))
    }

    fun saveRuleset(ruleset: Ruleset) {
        if (ruleset.isBuiltIn) return
        val sanitized = ruleset.copy(
            name = Ruleset.sanitizeName(ruleset.name).ifBlank {
                Ruleset.autoGeneratedName(
                    ruleset.boardWidth,
                    ruleset.boardHeight,
                    ruleset.topology,
                    ruleset.bonusLayout.kind,
                    ruleset.languageCodes
                )
            }
        )
        val custom = loadRulesets().filterNot { it.isBuiltIn || it.id == sanitized.id } + sanitized
        val arr = JSONArray().apply { custom.forEach { put(WireCodec.encodeRuleset(it)) } }
        writeAtomic(rulesetsFile, arr.toString(2))
    }

    fun deleteRuleset(rulesetId: String) {
        if (rulesetId == Ruleset.CLASSIC_ID) return
        val remaining = loadRulesets().filterNot { it.isBuiltIn || it.id == rulesetId }
        val arr = JSONArray().apply { remaining.forEach { put(WireCodec.encodeRuleset(it)) } }
        writeAtomic(rulesetsFile, arr.toString(2))
        val pinned = loadPinnedRulesetIds()
        if (rulesetId in pinned) {
            savePinnedRulesetIds(pinned - rulesetId)
        }
    }

    fun loadPinnedRulesetIds(): Set<String> {
        if (!pinnedRulesetsFile.exists()) return emptySet()
        return runCatching {
            val arr = JSONArray(pinnedRulesetsFile.readText())
            buildSet {
                for (i in 0 until arr.length()) {
                    val id = arr.optString(i, "").trim()
                    if (id.isNotEmpty()) add(id)
                }
            }
        }.getOrDefault(emptySet())
    }

    fun savePinnedRulesetIds(ids: Set<String>) {
        val arr = JSONArray().apply { ids.sorted().forEach { put(it) } }
        writeAtomic(pinnedRulesetsFile, arr.toString(2))
    }

    fun togglePinnedRulesetId(rulesetId: String): Set<String> {
        val current = loadPinnedRulesetIds()
        val next = if (rulesetId in current) current - rulesetId else current + rulesetId
        savePinnedRulesetIds(next)
        return next
    }

    fun loadCustomThemeDictionaries(): List<ThemeModeEngine.CustomThemeDictionary> {
        if (!customThemesFile.exists()) return emptyList()
        return runCatching {
            decodeCustomThemeDictionaries(JSONArray(readBoundedText(customThemesFile)))
        }.getOrDefault(emptyList())
    }

    fun saveCustomThemeDictionary(
        dictionary: ThemeModeEngine.CustomThemeDictionary
    ): List<ThemeModeEngine.CustomThemeDictionary> {
        val cleanName = ThemeModeEngine.sanitizeCustomName(dictionary.name)
        val cleanWords = ThemeModeEngine.parseCustomWordInput(dictionary.words.joinToString("\n")).words
        if (cleanName.isBlank() || cleanWords.size < ThemeModeEngine.MIN_CUSTOM_WORDS) {
            return loadCustomThemeDictionaries()
        }
        val normalized = dictionary.copy(
            name = cleanName,
            words = cleanWords,
            updatedAtEpochMs = dictionary.updatedAtEpochMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        )
        val updated = (loadCustomThemeDictionaries().filterNot { it.id == normalized.id } + normalized)
            .sortedByDescending { it.updatedAtEpochMs }
            .take(50)
        writeAtomic(customThemesFile, encodeCustomThemeDictionaries(updated).toString(2))
        return updated
    }

    fun deleteCustomThemeDictionary(id: String): List<ThemeModeEngine.CustomThemeDictionary> {
        val updated = loadCustomThemeDictionaries().filterNot { it.id == id }
        writeAtomic(customThemesFile, encodeCustomThemeDictionaries(updated).toString(2))
        return updated
    }

    private fun encodeCustomThemeDictionaries(
        list: List<ThemeModeEngine.CustomThemeDictionary>
    ): JSONArray = JSONArray().apply {
        list.forEach { dict ->
            put(JSONObject().apply {
                put("id", dict.id)
                put("name", dict.name)
                put("updatedAtEpochMs", dict.updatedAtEpochMs)
                put("words", JSONArray().apply { dict.words.forEach { put(it) } })
            })
        }
    }

    private fun decodeCustomThemeDictionaries(
        arr: JSONArray
    ): List<ThemeModeEngine.CustomThemeDictionary> {
        val out = ArrayList<ThemeModeEngine.CustomThemeDictionary>()
        val cap = minOf(arr.length(), 50)
        for (i in 0 until cap) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id", "").trim()
            val name = ThemeModeEngine.sanitizeCustomName(o.optString("name", ""))
            if (id.isBlank() || name.isBlank()) continue
            val wordsArr = o.optJSONArray("words") ?: continue
            val words = ArrayList<String>(wordsArr.length())
            val wCap = minOf(wordsArr.length(), ThemeModeEngine.MAX_CUSTOM_WORDS)
            for (j in 0 until wCap) {
                val w = wordsArr.optString(j, "").trim().uppercase()
                if (w.length in 2..ThemeModeEngine.BOARD_SIZE && w.all { it in 'A'..'Z' }) {
                    words.add(w)
                }
            }
            val uniqueSorted = words.distinct().sorted()
            if (uniqueSorted.size >= ThemeModeEngine.MIN_CUSTOM_WORDS) {
                out.add(
                    ThemeModeEngine.CustomThemeDictionary(
                        id = id,
                        name = name,
                        words = uniqueSorted,
                        updatedAtEpochMs = o.optLong("updatedAtEpochMs", 0L)
                    )
                )
            }
        }
        return out.sortedByDescending { it.updatedAtEpochMs }
    }

    fun loadGrowingBoardStats(): GrowingBoardStatsSummary {
        if (growingBoardStatsFile.exists()) {
            return runCatching {
                decodeGrowingBoardStats(JSONObject(growingBoardStatsFile.readText()))
            }.getOrDefault(GrowingBoardStatsSummary())
        }
        // One-time backfill from existing Growing Board entries in match history
        val backfilled = backfillGrowingBoardStatsFromHistory()
        if (backfilled.hasAnyRecord) {
            saveGrowingBoardStats(backfilled)
        }
        return backfilled
    }

    fun saveGrowingBoardStats(summary: GrowingBoardStatsSummary) {
        writeAtomic(growingBoardStatsFile, encodeGrowingBoardStats(summary).toString(2))
    }

    fun recordGrowingBoardProgress(
        modeName: String,
        hardModeDecay: Boolean,
        peakBoardSize: Int,
        highestStage: Int,
        score: Int,
        incrementGamesPlayed: Boolean = true
    ): GrowingBoardStatsSummary {
        val cur = loadGrowingBoardStats()
        val cleanScore = score.coerceAtLeast(0)
        val cleanSize = peakBoardSize.coerceAtLeast(0)
        val cleanStage = highestStage.coerceAtLeast(0)
        val next = GrowingBoardStatsSummary(
            gamesPlayed = cur.gamesPlayed + if (incrementGamesPlayed) 1 else 0,
            bestBoardSize = maxOf(cur.bestBoardSize, cleanSize),
            bestStageReached = maxOf(cur.bestStageReached, cleanStage),
            bestSoloScore = if (modeName == "SOLO") maxOf(cur.bestSoloScore, cleanScore) else cur.bestSoloScore,
            bestCoopScore = if (modeName == "COOPERATIVE") maxOf(cur.bestCoopScore, cleanScore) else cur.bestCoopScore,
            bestCompetitiveScore = if (modeName == "COMPETITIVE") maxOf(cur.bestCompetitiveScore, cleanScore) else cur.bestCompetitiveScore,
            bestHardDecayBoardSize = if (hardModeDecay) maxOf(cur.bestHardDecayBoardSize, cleanSize) else cur.bestHardDecayBoardSize
        )
        saveGrowingBoardStats(next)
        return next
    }

    private fun backfillGrowingBoardStatsFromHistory(): GrowingBoardStatsSummary {
        val gbEntries = loadHistory().filter { it.rulesetName.startsWith("Growing Board") }
        if (gbEntries.isEmpty()) return GrowingBoardStatsSummary()
        var games = 0
        var bestSize = 0
        var bestStage = 0
        var bestSolo = 0
        var bestCoop = 0
        var bestComp = 0
        var bestDecay = 0
        for (entry in gbEntries) {
            games++
            val parsedSize = entry.boardSizeLabel
                .substringBefore('×')
                .substringBefore('x')
                .trim()
                .toIntOrNull() ?: 0
            bestSize = maxOf(bestSize, parsedSize)
            if (parsedSize >= 5) {
                bestStage = maxOf(bestStage, ((parsedSize - 5) / 2) + 1)
            }
            val isCoop = entry.rulesetName.contains("Co-op", ignoreCase = true)
            val isComp = entry.rulesetName.contains("Competitive", ignoreCase = true)
            val isDecay = entry.rulesetName.contains("Decay", ignoreCase = true)
            val score = if (isCoop) entry.finalScores.values.sum() else (entry.finalScores.values.maxOrNull() ?: 0)
            when {
                isCoop -> bestCoop = maxOf(bestCoop, score)
                isComp -> bestComp = maxOf(bestComp, score)
                else -> bestSolo = maxOf(bestSolo, score)
            }
            if (isDecay) {
                bestDecay = maxOf(bestDecay, parsedSize)
            }
        }
        return GrowingBoardStatsSummary(
            gamesPlayed = games,
            bestBoardSize = bestSize,
            bestStageReached = bestStage,
            bestSoloScore = bestSolo,
            bestCoopScore = bestCoop,
            bestCompetitiveScore = bestComp,
            bestHardDecayBoardSize = bestDecay
        )
    }

    private fun encodeGrowingBoardStats(s: GrowingBoardStatsSummary): JSONObject = JSONObject().apply {
        put("gamesPlayed", s.gamesPlayed)
        put("bestBoardSize", s.bestBoardSize)
        put("bestStageReached", s.bestStageReached)
        put("bestSoloScore", s.bestSoloScore)
        put("bestCoopScore", s.bestCoopScore)
        put("bestCompetitiveScore", s.bestCompetitiveScore)
        put("bestHardDecayBoardSize", s.bestHardDecayBoardSize)
    }

    private fun decodeGrowingBoardStats(o: JSONObject): GrowingBoardStatsSummary = GrowingBoardStatsSummary(
        gamesPlayed = o.optInt("gamesPlayed", 0).coerceAtLeast(0),
        bestBoardSize = o.optInt("bestBoardSize", 0).coerceAtLeast(0),
        bestStageReached = o.optInt("bestStageReached", 0).coerceAtLeast(0),
        bestSoloScore = o.optInt("bestSoloScore", 0).coerceAtLeast(0),
        bestCoopScore = o.optInt("bestCoopScore", 0).coerceAtLeast(0),
        bestCompetitiveScore = o.optInt("bestCompetitiveScore", 0).coerceAtLeast(0),
        bestHardDecayBoardSize = o.optInt("bestHardDecayBoardSize", 0).coerceAtLeast(0)
    )

    fun loadItemUnlockProgress(): com.competitivewords.core.engine.ItemUnlockProgress {
        if (!itemModeProgressFile.exists()) return com.competitivewords.core.engine.ItemUnlockProgress()
        return runCatching {
            decodeItemUnlockProgress(JSONObject(itemModeProgressFile.readText()))
        }.getOrDefault(com.competitivewords.core.engine.ItemUnlockProgress())
    }

    fun saveItemUnlockProgress(progress: com.competitivewords.core.engine.ItemUnlockProgress) {
        writeAtomic(itemModeProgressFile, encodeItemUnlockProgress(progress).toString(2))
    }

    private fun encodeItemUnlockProgress(p: com.competitivewords.core.engine.ItemUnlockProgress): JSONObject = JSONObject().apply {
        put("matchesPlayed", p.matchesPlayed)
        put("matchesWon", p.matchesWon)
        put("totalPointsScored", p.totalPointsScored)
        put("totalWordsPlayed", p.totalWordsPlayed)
        put("totalItemsUsed", p.totalItemsUsed)
        put("bestSingleWordScore", p.bestSingleWordScore)
        put("longestWordLength", p.longestWordLength)
        put("itemDropsClaimed", p.itemDropsClaimed)
        put("stackedTilesPlayed", p.stackedTilesPlayed)
        put("maxWordsInSinglePlay", p.maxWordsInSinglePlay)
        put("palindromesPlayed", p.palindromesPlayed)
        put("grid2x2Count", p.grid2x2Count)
        put("grid3x3Count", p.grid3x3Count)
        put("doubleLetterWordsPlayed", p.doubleLetterWordsPlayed)
        put("highValueTileWordsPlayed", p.highValueTileWordsPlayed)
        put("blankTileWordsPlayed", p.blankTileWordsPlayed)
        put("edgeTilesPlayed", p.edgeTilesPlayed)
        put("cornerTilesPlayed", p.cornerTilesPlayed)
        put("playedTargetWords", JSONArray(p.playedTargetWords.sorted()))
        put("itemUsageCounts", JSONObject().apply {
            p.itemUsageCounts.forEach { (id, cnt) ->
                if (cnt > 0) put(id, cnt)
            }
        })
        put("sandboxAllUnlocked", p.sandboxAllUnlocked)
        put("unlockedItemIds", JSONArray(p.unlockedItemIds.sorted()))
        put("unlockedAchievementIds", JSONArray(p.unlockedAchievementIds.map { it.name }.sorted()))
    }

    private fun decodeItemUnlockProgress(o: JSONObject): com.competitivewords.core.engine.ItemUnlockProgress {
        val ids = LinkedHashSet<String>()
        ids.addAll(com.competitivewords.core.engine.ItemUnlockProgress.starterItemIds())
        val arr = o.optJSONArray("unlockedItemIds")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val id = arr.optString(i, "").trim()
                if (id.isNotEmpty()) ids.add(id)
            }
        }
        val achIds = LinkedHashSet<AchievementId>()
        val achArr = o.optJSONArray("unlockedAchievementIds")
        if (achArr != null) {
            for (i in 0 until achArr.length()) {
                val rawName = achArr.optString(i, "").trim()
                val canonicalName = if (rawName == "DAILY_STREAK_7") AchievementId.DAILY_CHALLENGES_7.name else rawName
                runCatching { AchievementId.valueOf(canonicalName) }.getOrNull()?.let { achIds.add(it) }
            }
        }
        val targets = LinkedHashSet<String>()
        val targetArr = o.optJSONArray("playedTargetWords")
        if (targetArr != null) {
            for (i in 0 until targetArr.length()) {
                val w = targetArr.optString(i, "").trim().uppercase()
                if (w.isNotEmpty()) targets.add(w)
            }
        }
        val usageMap = LinkedHashMap<String, Int>()
        val usageObj = o.optJSONObject("itemUsageCounts")
        if (usageObj != null) {
            val keys = usageObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = usageObj.optInt(k, 0).coerceAtLeast(0)
                if (k.isNotBlank() && v > 0) usageMap[k] = v
            }
        }
        return com.competitivewords.core.engine.ItemUnlockProgress(
            matchesPlayed = o.optInt("matchesPlayed", 0).coerceAtLeast(0),
            matchesWon = o.optInt("matchesWon", 0).coerceAtLeast(0),
            totalPointsScored = o.optInt("totalPointsScored", 0).coerceAtLeast(0),
            totalWordsPlayed = o.optInt("totalWordsPlayed", 0).coerceAtLeast(0),
            totalItemsUsed = o.optInt("totalItemsUsed", 0).coerceAtLeast(0),
            bestSingleWordScore = o.optInt("bestSingleWordScore", 0).coerceAtLeast(0),
            longestWordLength = o.optInt("longestWordLength", 0).coerceAtLeast(0),
            itemDropsClaimed = o.optInt("itemDropsClaimed", 0).coerceAtLeast(0),
            stackedTilesPlayed = o.optInt("stackedTilesPlayed", 0).coerceAtLeast(0),
            maxWordsInSinglePlay = o.optInt("maxWordsInSinglePlay", 0).coerceAtLeast(0),
            palindromesPlayed = o.optInt("palindromesPlayed", 0).coerceAtLeast(0),
            grid2x2Count = o.optInt("grid2x2Count", 0).coerceAtLeast(0),
            grid3x3Count = o.optInt("grid3x3Count", 0).coerceAtLeast(0),
            doubleLetterWordsPlayed = o.optInt("doubleLetterWordsPlayed", 0).coerceAtLeast(0),
            highValueTileWordsPlayed = o.optInt("highValueTileWordsPlayed", 0).coerceAtLeast(0),
            blankTileWordsPlayed = o.optInt("blankTileWordsPlayed", 0).coerceAtLeast(0),
            edgeTilesPlayed = o.optInt("edgeTilesPlayed", 0).coerceAtLeast(0),
            cornerTilesPlayed = o.optInt("cornerTilesPlayed", 0).coerceAtLeast(0),
            playedTargetWords = targets,
            itemUsageCounts = usageMap.toMap(),
            unlockedItemIds = ids,
            unlockedAchievementIds = achIds,
            sandboxAllUnlocked = o.optBoolean("sandboxAllUnlocked", false)
        )
    }

    /**
     * Synchronizes persisted [ItemUnlockProgress] with officially unlocked [AchievementId]s so
     * achievements earned in any game mode unlock their bound Item Mode items immediately.
     */
    fun syncItemProgressWithAchievements(
        unlockedAchievements: Set<AchievementId>
    ): Pair<com.competitivewords.core.engine.ItemUnlockProgress, List<com.competitivewords.core.engine.ItemType>> {
        val current = loadItemUnlockProgress()
        val (synced, newlyUnlocked) = current.withSyncedAchievements(unlockedAchievements)
        if (synced != current) {
            saveItemUnlockProgress(synced)
        }
        return synced to newlyUnlocked
    }

    /** Deletes local stats and history. Returns the names of files that are still there afterwards. */
    fun clearLocalStatsAndHistory(): List<String> {
        val files = listOf(
            historyFile, dailyProgressFile, achievementsFile, wordBankFile,
            duplicateStatsFile, growingBoardStatsFile, itemModeProgressFile, legacyActiveMatchFile
        ) + activeMatchesDir.listFiles().orEmpty()
        return deleteAndListLeftovers(files)
    }

    /**
     * Deletes local data (and the custom rulesets when asked). Returns the names of files that could
     * not be deleted, so the caller can report a partial clear instead of claiming success.
     */
    fun clearAllLocalData(includeCustomRulesets: Boolean): List<String> {
        val leftovers = clearLocalStatsAndHistory()
        if (!includeCustomRulesets) return leftovers
        return leftovers + deleteAndListLeftovers(
            listOf(rulesetsFile, overridesFile, pinnedRulesetsFile, quickPlayFile, customThemesFile)
        )
    }

    private fun deleteAndListLeftovers(files: List<File>): List<String> = files.mapNotNull { file ->
        file.delete()
        file.name.takeIf { file.exists() }
    }

    fun loadOverrideLists(): List<WordOverrideList> {
        if (!overridesFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(overridesFile.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val added = buildSet {
                    val a = o.optJSONArray("added") ?: JSONArray()
                    for (j in 0 until a.length()) add(a.getString(j))
                }
                val banned = buildSet {
                    val b = o.optJSONArray("banned") ?: JSONArray()
                    for (j in 0 until b.length()) add(b.getString(j))
                }
                WordOverrideList(o.getString("id"), o.getString("name"), added, banned)
            }
        }.getOrDefault(emptyList())
    }

    fun saveOverrideList(list: WordOverrideList) {
        val existing = loadOverrideLists().filterNot { it.id == list.id } + list
        val arr = JSONArray().apply {
            existing.forEach { item ->
                put(JSONObject().apply {
                    put("id", item.id)
                    put("name", item.name)
                    put("added", JSONArray(item.addedWords.toList()))
                    put("banned", JSONArray(item.bannedWords.toList()))
                })
            }
        }
        writeAtomic(overridesFile, arr.toString(2))
    }

    fun loadHistory(): List<MatchHistoryEntry> {
        if (!historyFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(historyFile.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val names = buildMap { o.getJSONObject("names").let { n -> n.keys().forEach { put(it.toInt(), n.getString(it)) } } }
                val pids = buildMap { o.getJSONObject("pids").let { n -> n.keys().forEach { put(it.toInt(), n.getString(it)) } } }
                val scores = buildMap { o.getJSONObject("scores").let { n -> n.keys().forEach { put(it.toInt(), n.getInt(it)) } } }
                val board = o.optJSONObject("board")?.let { decodeBoardSnapshot(it) }
                val summaries = o.optJSONArray("turnSummaries")?.let { ts ->
                    (0 until ts.length()).map { idx -> ts.getString(idx) }
                } ?: emptyList()
                val playRecords = o.optJSONArray("playRecords")?.let { pr ->
                    decodePlayTurnRecords(pr)
                } ?: emptyList()
                val initialBag = o.optJSONArray("initialBag")?.let { arr ->
                    (0 until arr.length()).mapNotNull { idx -> runCatching { decodeTile(arr.getJSONObject(idx)) }.getOrNull() }
                } ?: emptyList()
                val rulesetSnap = o.optJSONObject("rulesetSnap")?.let { ro ->
                    runCatching { WireCodec.decodeRuleset(ro) }.getOrNull()
                }
                val seatsSnap = o.optJSONArray("seatsSnap")?.let { sa ->
                    (0 until sa.length()).mapNotNull { idx -> runCatching { decodeSeat(sa.getJSONObject(idx)) }.getOrNull() }
                } ?: emptyList()
                MatchHistoryEntry(
                    matchId = o.getString("matchId"),
                    rulesetName = o.getString("rulesetName"),
                    boardSizeLabel = o.getString("boardSize"),
                    topologyLabel = o.getString("topology"),
                    completedEpochMs = o.getLong("completed"),
                    playerNamesBySeat = names,
                    playerIdsBySeat = pids,
                    finalScores = scores,
                    highestWord = o.optString("bestWord", "—"),
                    highestWordScore = o.optInt("bestWordScore", 0),
                    totalTurns = o.optInt("turns", 0),
                    endReason = o.optString("reason", ""),
                    finalBoard = board,
                    turnSummaries = summaries,
                    playTurnRecords = playRecords,
                    rackSize = o.optInt("rackSize", 7),
                    fullRackBonus = o.optInt("fullRackBonus", 50),
                    initialBagTiles = initialBag,
                    rulesetSnapshot = rulesetSnap,
                    seatsSnapshot = seatsSnap,
                    nonPlayTurnRecords = o.optJSONArray("nonPlayRecords")?.let { decodeNonPlayTurnRecords(it) },
                    isReplay = o.optBoolean("isReplay", false),
                    usedHints = o.optBoolean("usedHints", false),
                    ownerUsedHints = o.optBoolean("ownerUsedHints", o.optBoolean("usedHints", false)),
                    missedPlays = o.optJSONArray("missedPlays")?.let { mpArr ->
                        (0 until mpArr.length()).mapNotNull { idx ->
                            val mp = mpArr.optJSONObject(idx) ?: return@mapNotNull null
                            val actualWords = mp.optJSONArray("actualWords")?.let { aw ->
                                (0 until aw.length()).map { aw.optString(it) }.filter { it.isNotBlank() }
                            }.orEmpty()
                            val bestWords = mp.optJSONArray("bestWords")?.let { bw ->
                                (0 until bw.length()).map { bw.optString(it) }.filter { it.isNotBlank() }
                            }.orEmpty()
                            if (bestWords.isEmpty()) return@mapNotNull null
                            val suggested = mp.optJSONArray("sp")?.let { spArr ->
                                (0 until spArr.length()).mapNotNull { sIdx ->
                                    val so = spArr.optJSONObject(sIdx) ?: return@mapNotNull null
                                    val sym = so.optString("s", "")
                                    if (sym.isEmpty()) return@mapNotNull null
                                    MatchCoach.SuggestedTilePlacement(
                                        coord = Coord(so.optInt("x", 0), so.optInt("y", 0)),
                                        symbol = sym,
                                        points = so.optInt("p", 0),
                                        isBlank = so.optBoolean("b", false)
                                    )
                                }
                            }.orEmpty()
                            val leaveReason = mp.optString("leaveReason", "").takeIf { it.isNotBlank() }?.let { code ->
                                runCatching { com.competitivewords.core.ai.RackLeaveEvaluator.LeaveReasonCode.valueOf(code) }.getOrNull()
                            }
                            val coachMode = mp.optString("coachMode", "").takeIf { it.isNotBlank() }?.let { mode ->
                                runCatching { com.competitivewords.core.ai.RackLeaveEvaluator.CoachMode.valueOf(mode) }.getOrNull()
                            } ?: com.competitivewords.core.ai.RackLeaveEvaluator.CoachMode.MAX_POINTS
                            val keptSymbols = mp.optJSONArray("keptLeave")?.let { kl ->
                                (0 until kl.length()).map { kl.optString(it) }.filter { it.isNotBlank() }
                            }.orEmpty()
                            MatchCoach.MissedPlayHighlight(
                                turnNumber = mp.optInt("turn", 1),
                                actualScore = mp.optInt("actualScore", 0),
                                actualWords = actualWords,
                                bestWords = bestWords,
                                bestScore = mp.optInt("bestScore", 0),
                                pointsMissed = mp.optInt("pointsMissed", 0),
                                hasHouseRuleBonus = mp.optBoolean("houseBonus", false),
                                suggestedPlacements = suggested,
                                leaveEquity = mp.optDouble("leaveEq", 0.0),
                                leaveReasonCode = leaveReason,
                                keptLeaveSymbols = keptSymbols,
                                coachMode = coachMode
                            )
                        }
                    }.orEmpty(),
                    isFavorite = o.optBoolean("isFavorite", false),
                    cloudRoomId = o.optString("cloudRoomId", "").takeIf { it.isNotBlank() },
                    eloFrozen = o.optBoolean("eloFrozen", false),
                    cheatProof = o.optBoolean("cheatProof", false),
                    shiftHistory = o.optJSONArray("shiftHistory")?.let { arr ->
                        (0 until arr.length()).mapNotNull { idx ->
                            arr.optJSONObject(idx)?.let { decodeExecutedBoardShift(it) }
                        }
                    }.orEmpty(),
                    scoreAdjustments = decodeScoreAdjustments(o.optJSONArray("scoreAdj")),
                    removedTiles = decodeRemovedTiles(o.optJSONArray("removed")),
                    resignedSeats = decodeResignedSeats(o),
                    teamWon = decodeTeamWon(o)
                )
            }
        }.getOrDefault(emptyList())
    }

    /** Co-op Crossword wins saved before "teamWon" was stored still say so in their end reason. */
    private fun decodeTeamWon(entry: JSONObject): Boolean? = when {
        entry.has("teamWon") -> entry.optBoolean("teamWon")
        entry.optString("reason").matches(COOP_WIN_REASON) -> true
        else -> null
    }

    /** Entries saved before "resigned" was stored still list the resignation among their turns. */
    private fun decodeResignedSeats(entry: JSONObject): Set<Int> {
        entry.optJSONArray("resigned")?.let { arr -> return (0 until arr.length()).map { arr.getInt(it) }.toSet() }
        return entry.optJSONArray("nonPlayRecords")?.let { decodeNonPlayTurnRecords(it) }.orEmpty()
            .filter { it.action is TurnAction.Resign }.map { it.seatIndex }.toSet()
    }

    fun recordCompletedMatch(
        state: MatchState,
        initialBagTiles: List<Tile> = emptyList(),
        isReplay: Boolean = false,
        usedHints: Boolean = false,
        cloudRoomId: String? = null,
        cheatProof: Boolean = false
    ) {
        val bestWord = state.turnHistory.flatMap { it.formedWords }.maxByOrNull { it.score }
        val namesBySeat = state.seats.associate { it.seatIndex to it.displayName }
        val summaries = state.turnHistory.map { rec ->
            val actor = namesBySeat[rec.seatIndex] ?: "Seat ${rec.seatIndex + 1}"
            when (val act = rec.action) {
                is TurnAction.PlayWords -> {
                    val words = rec.formedWords.joinToString(", ") { it.word }
                    "#${rec.turnNumber} $actor: $words (+${rec.scoreDelta})"
                }
                is TurnAction.TileSwap -> "#${rec.turnNumber} $actor: Swapped ${act.tileIds.size} tile(s)"
                is TurnAction.Pass -> "#${rec.turnNumber} $actor: Pass"
                is TurnAction.Resign -> "#${rec.turnNumber} $actor: Resigned"
            }
        }
        val playRecords = state.turnHistory.filter { it.action is TurnAction.PlayWords }
        val existingHistory = loadHistory()
        val prevFav = existingHistory.firstOrNull { it.matchId == state.matchId }?.isFavorite == true
        val entry = MatchHistoryEntry(
            matchId = state.matchId,
            rulesetName = state.ruleset.name,
            boardSizeLabel = "${state.ruleset.boardWidth}×${state.ruleset.boardHeight}",
            topologyLabel = state.ruleset.topology.label,
            completedEpochMs = System.currentTimeMillis(),
            playerNamesBySeat = namesBySeat,
            playerIdsBySeat = state.seats.associate { it.seatIndex to it.playerId },
            finalScores = state.scores,
            highestWord = bestWord?.word ?: "—",
            highestWordScore = bestWord?.score ?: 0,
            totalTurns = state.turnHistory.size,
            endReason = state.endReason ?: "Finished",
            finalBoard = state.board,
            turnSummaries = summaries,
            playTurnRecords = playRecords,
            nonPlayTurnRecords = state.turnHistory.filter { it.action !is TurnAction.PlayWords },
            scoreAdjustments = state.scoreAdjustments,
            removedTiles = state.removedTiles,
            rackSize = state.ruleset.rackSize,
            fullRackBonus = state.ruleset.fullRackBonus,
            initialBagTiles = initialBagTiles,
            rulesetSnapshot = state.ruleset,
            seatsSnapshot = state.seats,
            isReplay = isReplay,
            usedHints = usedHints,
            // On a shared phone the hint may have been someone else's.
            ownerUsedHints = state.matchId in loadHintedMatchIds() ||
                (usedHints && state.seats.count { it.kind == PlayerKind.HUMAN } <= 1),
            isFavorite = prevFav,
            cloudRoomId = cloudRoomId,
            eloFrozen = state.eloFrozen || state.ruleset.handicapBlankDeficit > 0,
            cheatProof = cheatProof,
            shiftHistory = state.shiftHistory,
            resignedSeats = state.resignedSeats
        )
        val updated = listOf(entry) + existingHistory.filterNot { it.matchId == entry.matchId }
        writeHistoryEntries(updated)
    }

    fun saveMatchHistoryEntry(entry: MatchHistoryEntry): List<MatchHistoryEntry> {
        val existingHistory = loadHistory()
        val updated = listOf(entry) + existingHistory.filterNot { it.matchId == entry.matchId }
        writeHistoryEntries(updated)
        return updated
    }

    fun toggleFavoriteMatch(matchId: String): List<MatchHistoryEntry> {
        val existing = loadHistory()
        if (existing.none { it.matchId == matchId }) return existing
        val updated = existing.map { entry ->
            if (entry.matchId == matchId) entry.copy(isFavorite = !entry.isFavorite) else entry
        }
        writeHistoryEntries(updated)
        return updated
    }

    fun deleteHistoryMatch(matchId: String): List<MatchHistoryEntry> {
        val existing = loadHistory()
        val updated = existing.filterNot { it.matchId == matchId }
        if (updated.size != existing.size) writeHistoryEntries(updated)
        return updated
    }

    fun attachMissedPlaysToHistory(matchId: String, highlights: List<MatchCoach.MissedPlayHighlight>) {
        if (highlights.isEmpty()) return
        val existing = loadHistory()
        if (existing.none { it.matchId == matchId }) return
        val updated = existing.map { entry ->
            if (entry.matchId == matchId) entry.copy(missedPlays = highlights) else entry
        }
        writeHistoryEntries(updated)
    }

    private fun writeHistoryEntries(entries: List<MatchHistoryEntry>) {
        val arr = JSONArray().apply {
            entries.forEach { e ->
                put(JSONObject().apply {
                    put("matchId", e.matchId)
                    put("rulesetName", e.rulesetName)
                    put("boardSize", e.boardSizeLabel)
                    put("topology", e.topologyLabel)
                    put("completed", e.completedEpochMs)
                    put("names", JSONObject().apply { e.playerNamesBySeat.forEach { (k, v) -> put(k.toString(), v) } })
                    put("pids", JSONObject().apply { e.playerIdsBySeat.forEach { (k, v) -> put(k.toString(), v) } })
                    put("scores", JSONObject().apply { e.finalScores.forEach { (k, v) -> put(k.toString(), v) } })
                    put("bestWord", e.highestWord)
                    put("bestWordScore", e.highestWordScore)
                    put("turns", e.totalTurns)
                    put("reason", e.endReason)
                    e.finalBoard?.let { put("board", encodeBoardSnapshot(it)) }
                    put("turnSummaries", JSONArray(e.turnSummaries))
                    put("playRecords", encodePlayTurnRecords(e.playTurnRecords))
                    put("rackSize", e.rackSize)
                    put("fullRackBonus", e.fullRackBonus)
                    if (e.initialBagTiles.isNotEmpty()) {
                        put("initialBag", JSONArray().apply { e.initialBagTiles.forEach { put(encodeTile(it)) } })
                    }
                    e.rulesetSnapshot?.let { put("rulesetSnap", WireCodec.encodeRuleset(it)) }
                    if (e.seatsSnapshot.isNotEmpty()) {
                        put("seatsSnap", JSONArray().apply { e.seatsSnapshot.forEach { put(encodeSeat(it)) } })
                    }
                    if (e.isReplay) put("isReplay", true)
                    if (e.usedHints) put("usedHints", true)
                    if (e.ownerUsedHints != e.usedHints) put("ownerUsedHints", e.ownerUsedHints)
                    if (e.missedPlays.isNotEmpty()) put("missedPlays", encodeMissedPlays(e.missedPlays))
                    if (e.isFavorite) put("isFavorite", true)
                    e.cloudRoomId?.let { put("cloudRoomId", it) }
                    if (e.eloFrozen) put("eloFrozen", true)
                    if (e.cheatProof) put("cheatProof", true)
                    e.teamWon?.let { put("teamWon", it) }
                    e.nonPlayTurnRecords?.let { put("nonPlayRecords", encodeNonPlayTurnRecords(it)) }
                    if (e.resignedSeats.isNotEmpty()) put("resigned", JSONArray(e.resignedSeats.toList()))
                    if (e.scoreAdjustments.isNotEmpty()) put("scoreAdj", encodeScoreAdjustments(e.scoreAdjustments))
                    if (e.removedTiles.isNotEmpty()) put("removed", encodeRemovedTiles(e.removedTiles))
                    if (e.shiftHistory.isNotEmpty()) {
                        put("shiftHistory", JSONArray().apply {
                            e.shiftHistory.forEach { put(encodeExecutedBoardShift(it)) }
                        })
                    }
                })
            }
        }
        writeAtomic(historyFile, arr.toString())
    }

    private fun encodeMissedPlays(highlights: List<MatchCoach.MissedPlayHighlight>): JSONArray = JSONArray().apply {
        highlights.forEach { mp ->
            put(JSONObject().apply {
                put("turn", mp.turnNumber)
                put("actualScore", mp.actualScore)
                put("actualWords", JSONArray(mp.actualWords))
                put("bestWords", JSONArray(mp.bestWords))
                put("bestScore", mp.bestScore)
                put("pointsMissed", mp.pointsMissed)
                if (mp.hasHouseRuleBonus) put("houseBonus", true)
                put("leaveEq", mp.leaveEquity)
                mp.leaveReasonCode?.let { put("leaveReason", it.name) }
                put("coachMode", mp.coachMode.name)
                if (mp.keptLeaveSymbols.isNotEmpty()) put("keptLeave", JSONArray(mp.keptLeaveSymbols))
                if (mp.suggestedPlacements.isNotEmpty()) {
                    put("sp", JSONArray().apply {
                        mp.suggestedPlacements.forEach { sp ->
                            put(JSONObject().apply {
                                put("x", sp.coord.x)
                                put("y", sp.coord.y)
                                put("s", sp.symbol)
                                put("p", sp.points)
                                if (sp.isBlank) put("b", true)
                            })
                        }
                    })
                }
            })
        }
    }

    private fun encodeNonPlayTurnRecords(records: List<TurnRecord>): JSONArray = JSONArray().apply {
        for (rec in records) {
            val kind = when (rec.action) {
                is TurnAction.TileSwap -> "SWAP"
                is TurnAction.Pass -> "PASS"
                is TurnAction.Resign -> "RESIGN"
                is TurnAction.PlayWords -> continue
            }
            put(JSONObject().apply {
                put("turn", rec.turnNumber)
                put("seat", rec.seatIndex)
                put("pid", rec.playerId)
                put("kind", kind)
                put("delta", rec.scoreDelta)
                put("ts", rec.timestampEpochMs)
                (rec.action as? TurnAction.TileSwap)?.let { swap ->
                    put("ids", JSONArray().apply { swap.tileIds.forEach { put(it) } })
                }
            })
        }
    }

    private fun decodeNonPlayTurnRecords(arr: JSONArray): List<TurnRecord> = (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        val action = when (o.optString("kind")) {
            "SWAP" -> TurnAction.TileSwap(
                o.optJSONArray("ids")?.let { ids -> (0 until ids.length()).map { ids.optInt(it) } }.orEmpty()
            )
            "PASS" -> TurnAction.Pass
            "RESIGN" -> TurnAction.Resign
            else -> return@mapNotNull null
        }
        TurnRecord(
            turnNumber = o.optInt("turn"),
            seatIndex = o.optInt("seat"),
            playerId = o.optString("pid"),
            action = action,
            formedWords = emptyList(),
            scoreDelta = o.optInt("delta"),
            timestampEpochMs = o.optLong("ts")
        )
    }

    private fun encodePlayTurnRecords(records: List<TurnRecord>): JSONArray = JSONArray().apply {
        for (rec in records) {
            val play = rec.action as? TurnAction.PlayWords ?: continue
            put(JSONObject().apply {
                put("turn", rec.turnNumber)
                put("seat", rec.seatIndex)
                put("pid", rec.playerId)
                put("delta", rec.scoreDelta)
                put("ts", rec.timestampEpochMs)
                put("placements", JSONArray().apply {
                    for (p in play.placements) {
                        put(JSONObject().apply {
                            put("x", p.coord.x)
                            put("y", p.coord.y)
                            put("id", p.tileId)
                            p.assignedBlankSymbol?.let { put("asgn", it) }
                        })
                    }
                })
                if (play.blankExchanges.isNotEmpty()) {
                    put("bx", JSONArray().apply {
                        for (ex in play.blankExchanges) {
                            put(JSONObject().apply {
                                put("x", ex.boardCoord.x)
                                put("y", ex.boardCoord.y)
                                put("id", ex.rackTileId)
                            })
                        }
                    })
                }
                put("words", JSONArray().apply {
                    for (fw in rec.formedWords) {
                        put(JSONObject().apply {
                            put("w", fw.word)
                            put("axis", fw.axis.name)
                            put("score", fw.score)
                            put("loop", fw.isClosedLoop)
                            if (fw.isReversed) put("rev", true)
                            if (fw.bidirectionalBonus != BidirectionalWordBonus.NONE) put("bb", fw.bidirectionalBonus.name)
                            if (!fw.reverseWord.isNullOrEmpty()) put("rw", fw.reverseWord)
                            put("coords", JSONArray().apply {
                                for (c in fw.coords) {
                                    put(JSONObject().apply { put("x", c.x); put("y", c.y) })
                                }
                            })
                            if (fw.tileSnapshots.isNotEmpty()) {
                                put("tiles", JSONArray().apply {
                                    for (ts in fw.tileSnapshots) {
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
            })
        }
    }

    private fun decodePlayTurnRecords(arr: JSONArray): List<TurnRecord> = runCatching {
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val placements = buildList {
                    val pa = o.optJSONArray("placements") ?: JSONArray()
                    for (j in 0 until pa.length()) {
                        val po = pa.getJSONObject(j)
                        add(
                            TilePlacementInput(
                                coord = Coord(po.getInt("x"), po.getInt("y")),
                                tileId = po.optInt("id", 0),
                                assignedBlankSymbol = po.optString("asgn").takeIf { it.isNotEmpty() }
                            )
                        )
                    }
                }
                val words = buildList {
                    val wa = o.optJSONArray("words") ?: JSONArray()
                    for (j in 0 until wa.length()) {
                        val wo = wa.getJSONObject(j)
                        val coords = buildList {
                            val ca = wo.optJSONArray("coords") ?: JSONArray()
                            for (k in 0 until ca.length()) {
                                val co = ca.getJSONObject(k)
                                add(Coord(co.getInt("x"), co.getInt("y")))
                            }
                        }
                        val tileSnaps = buildList {
                            wo.optJSONArray("tiles")?.let { ta ->
                                for (k in 0 until ta.length()) {
                                    val to = ta.getJSONObject(k)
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
                        add(
                            FormedWord(
                                word = wo.getString("w"),
                                axis = runCatching { Axis.valueOf(wo.getString("axis")) }.getOrDefault(Axis.HORIZONTAL),
                                coords = coords,
                                score = wo.getInt("score"),
                                isClosedLoop = wo.optBoolean("loop", false),
                                isReversed = wo.optBoolean("rev", false),
                                bidirectionalBonus = runCatching {
                                    BidirectionalWordBonus.valueOf(wo.optString("bb", BidirectionalWordBonus.NONE.name))
                                }.getOrDefault(BidirectionalWordBonus.NONE),
                                reverseWord = wo.optString("rw").takeIf { it.isNotEmpty() },
                                tileSnapshots = tileSnaps
                            )
                        )
                    }
                }
                val blankExchanges = buildList {
                    o.optJSONArray("bx")?.let { ba ->
                        for (j in 0 until ba.length()) {
                            val bo = ba.getJSONObject(j)
                            add(BlankExchange(Coord(bo.getInt("x"), bo.getInt("y")), bo.getInt("id")))
                        }
                    }
                }
                add(
                    TurnRecord(
                        turnNumber = o.getInt("turn"),
                        seatIndex = o.getInt("seat"),
                        playerId = o.optString("pid", ""),
                        action = TurnAction.PlayWords(placements, blankExchanges = blankExchanges),
                        formedWords = words,
                        scoreDelta = o.optInt("delta", 0),
                        timestampEpochMs = o.optLong("ts", 0L)
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun encodeBoardSnapshot(board: Board): JSONObject = JSONObject().apply {
        put("w", board.width)
        put("h", board.height)
        put("wrapH", board.topology.wrapHorizontal)
        put("wrapV", board.topology.wrapVertical)
        put("bonuses", JSONArray().apply {
            for ((coord, bonus) in board.bonusSquares) {
                if (bonus != BonusSquareType.NONE) {
                    put(JSONObject().apply {
                        put("x", coord.x); put("y", coord.y); put("b", bonus.name)
                    })
                }
            }
        })
        put("tiles", JSONArray().apply {
            for ((coord, placed) in board.placedTiles) {
                put(JSONObject().apply {
                    put("x", coord.x)
                    put("y", coord.y)
                    put("id", placed.tile.id)
                    put("sym", placed.tile.symbol)
                    put("pts", placed.tile.points)
                    put("blk", placed.tile.isBlank)
                    placed.tile.assignedBlankSymbol?.let { put("asgn", it) }
                    put("turn", placed.placedOnTurn)
                })
            }
        })
    }

    private fun decodeBoardSnapshot(o: JSONObject): Board? = runCatching {
        val w = o.getInt("w")
        val h = o.getInt("h")
        val topology = BoardTopology(o.optBoolean("wrapH", false), o.optBoolean("wrapV", false))
        val bonuses = HashMap<Coord, BonusSquareType>()
        o.optJSONArray("bonuses")?.let { arr ->
            for (i in 0 until arr.length()) {
                val bo = arr.getJSONObject(i)
                bonuses[Coord(bo.getInt("x"), bo.getInt("y"))] = BonusSquareType.valueOf(bo.getString("b"))
            }
        }
        val placed = HashMap<Coord, PlacedTile>()
        o.optJSONArray("tiles")?.let { arr ->
            for (i in 0 until arr.length()) {
                val to = arr.getJSONObject(i)
                val coord = Coord(to.getInt("x"), to.getInt("y"))
                val tile = Tile(
                    id = to.getInt("id"),
                    symbol = to.getString("sym"),
                    points = to.getInt("pts"),
                    isBlank = to.optBoolean("blk", false),
                    assignedBlankSymbol = to.optString("asgn").takeIf { it.isNotEmpty() }
                )
                placed[coord] = PlacedTile(coord, tile, to.optInt("turn", 0))
            }
        }
        Board(
            width = w,
            height = h,
            topology = topology,
            startZone = StartZone.forDimensions(w, h),
            bonusSquares = bonuses,
            placedTiles = placed
        )
    }.getOrNull()

    fun computeStats(localPublicKeyHex: String): PlayerStatsSummary {
        val history = loadHistory()
        if (history.isEmpty()) return PlayerStatsSummary()
        var wins = 0
        var losses = 0
        var totalMyScore = 0
        var myCount = 0
        var bestWord = "—"
        var bestWordScore = 0
        val h2h = HashMap<String, Pair<Int, Int>>()

        for (entry in history) {
            val mySeat = entry.playerIdsBySeat.entries.firstOrNull { it.value == localPublicKeyHex }?.key ?: continue
            val myScore = entry.finalScores[mySeat] ?: 0
            val won = mySeat in entry.winningSeats
            // Playing alone, or together without a goal to reach, is neither a win nor a loss.
            val hasResult = entry.teamWon != null || (entry.playerIdsBySeat.size > 1 && !entry.isCoop)
            if (hasResult) {
                if (won) wins++ else losses++
            }
            totalMyScore += myScore
            myCount++
            entry.bestWordOf(mySeat)?.let { (word, score) ->
                if (score > bestWordScore) {
                    bestWordScore = score
                    bestWord = word
                }
            }
            if (entry.isCoop) continue
            for ((seat, pid) in entry.playerIdsBySeat) {
                if (seat != mySeat) {
                    val prev = h2h[pid] ?: (0 to 0)
                    h2h[pid] = if (won) (prev.first + 1 to prev.second) else (prev.first to prev.second + 1)
                }
            }
        }
        return PlayerStatsSummary(
            matchesPlayed = myCount,
            wins = wins,
            losses = losses,
            highestScoringWord = bestWord,
            highestWordScore = bestWordScore,
            averageScore = if (myCount > 0) totalMyScore / myCount else 0,
            headToHeadWinsByPeerId = h2h
        )
    }

    fun loadNetworkSettings(): NetworkSettings {
        if (!networkFile.exists()) return NetworkSettings()
        return runCatching {
            val o = JSONObject(readBoundedText(networkFile, MAX_SMALL_FILE_BYTES))
            val stuns = o.optJSONArray("stuns")?.let { a ->
                (0 until minOf(a.length(), 16)).map { a.getString(it) }
            } ?: NetworkSettings().stunUrls
            val secretsRes = loadSecretsResult()
            val secretCred = (secretsRes as? SecretsLoadResult.Loaded)?.json?.optString(SECRET_TURN_CRED, "").orEmpty()
            val legacyCred = o.optString("turnCred", "")
            val resolvedCred = secretCred.ifBlank { legacyCred }
            val settings = NetworkSettings(
                signalingServerUrl = o.optString("signalingUrl", NetworkSettings().signalingServerUrl),
                stunUrls = stuns,
                turnUrl = o.optString("turnUrl", ""),
                turnUsername = o.optString("turnUser", ""),
                turnCredential = resolvedCred,
                autoImportMessageTurns = o.optBoolean("autoImportMessageTurns", false),
                useWebRedirectLinks = o.optBoolean("useWebRedirectLinks", false),
                serveWasmWebApp = o.optBoolean("serveWasmWebApp", false)
            )
            if (legacyCred.isNotBlank() && secretsRes !is SecretsLoadResult.Failed) {
                try { saveNetworkSettings(settings) } catch (_: Throwable) {}
            }
            settings
        }.getOrDefault(NetworkSettings())
    }

    fun saveNetworkSettings(settings: NetworkSettings): Unit = synchronized(settingsWriteLock) {
        val secretsRes = loadSecretsResult()
        if (secretsRes is SecretsLoadResult.Failed) {
            throw IllegalStateException("Refusing to overwrite unreadable encrypted secrets: ${secretsRes.reason}", secretsRes.cause)
        }
        val secrets = (secretsRes as? SecretsLoadResult.Loaded)?.json ?: JSONObject()
        if (settings.turnCredential.isNotBlank()) {
            secrets.put(SECRET_TURN_CRED, settings.turnCredential)
        } else {
            secrets.remove(SECRET_TURN_CRED)
        }
        // Commit encrypted secrets FIRST before updating network_settings.json
        saveSecretsJson(secrets)
        val o = JSONObject().apply {
            put("signalingUrl", settings.signalingServerUrl)
            put("stuns", JSONArray(settings.stunUrls.take(16)))
            put("turnUrl", settings.turnUrl)
            put("turnUser", settings.turnUsername)
            put("autoImportMessageTurns", settings.autoImportMessageTurns)
            put("useWebRedirectLinks", settings.useWebRedirectLinks)
            put("serveWasmWebApp", settings.serveWasmWebApp)
        }
        writeAtomic(networkFile, o.toString(2), ownerOnly = true)
    }

    fun computeAnalytics(localPublicKeyHex: String): PlayerAnalyticsEngine.AnalyticsReport {
        val history = loadHistory()
        if (history.isEmpty()) return PlayerAnalyticsEngine.AnalyticsReport()
        val records = history.mapNotNull { entry ->
            val mySeat = entry.playerIdsBySeat.entries.firstOrNull { it.value == localPublicKeyHex }?.key
                ?: return@mapNotNull null
            val myScore = entry.finalScores[mySeat] ?: 0
            // A partner in a co-op game is no opponent, so there is nobody to win from or be rated against.
            val opponents = entry.playerIdsBySeat
                .filterKeys { it != mySeat && !entry.isCoop }
                .map { (seat, pid) ->
                    val tier = if (pid.startsWith("ai-tier-")) pid.removePrefix("ai-tier-").toIntOrNull() else null
                    PlayerAnalyticsEngine.OpponentSummary(
                        peerId = pid,
                        displayName = entry.playerNamesBySeat[seat] ?: "Opponent",
                        aiTier = tier,
                        score = entry.finalScores[seat],
                        resigned = seat in entry.resignedSeats
                    )
                }
            val topOppScore = entry.finalScores
                .filterKeys { it != mySeat && !entry.isCoop }
                .values
                .maxOrNull()
            var wordsPlayed = 0
            var turnsPlayed = 0
            var bingosCount = 0
            var reverseWordsCount = 0
            var bidirectionalDoubleCount = 0
            var palindromeTripleCount = 0
            for (rec in entry.playTurnRecords) {
                if (rec.seatIndex != mySeat) continue
                val play = rec.action as? TurnAction.PlayWords ?: continue
                turnsPlayed++
                wordsPlayed += rec.formedWords.size
                for (fw in rec.formedWords) {
                    if (fw.isReversed) reverseWordsCount++
                    when (fw.bidirectionalBonus) {
                        BidirectionalWordBonus.BIDIRECTIONAL_DOUBLE -> bidirectionalDoubleCount++
                        BidirectionalWordBonus.PALINDROME_TRIPLE -> palindromeTripleCount++
                        BidirectionalWordBonus.NONE -> Unit
                    }
                }
                if (entry.fullRackBonus > 0 && play.placements.size >= entry.rackSize) {
                    bingosCount++
                }
            }
            val myBestWord = entry.bestWordOf(mySeat)
            PlayerAnalyticsEngine.CompletedMatchRecord(
                matchId = entry.matchId,
                completedEpochMs = entry.completedEpochMs,
                topologyLabel = entry.topologyLabel,
                boardSizeLabel = entry.boardSizeLabel,
                myScore = myScore,
                topOpponentScore = topOppScore,
                opponents = opponents,
                highestWord = myBestWord?.first ?: "—",
                highestWordScore = myBestWord?.second ?: 0,
                isReplay = entry.isReplay,
                usedHints = entry.usedHints,
                ownerUsedHints = entry.ownerUsedHints,
                wordsPlayed = wordsPlayed,
                turnsPlayed = turnsPlayed,
                bingosCount = bingosCount,
                reverseWordsCount = reverseWordsCount,
                bidirectionalDoubleCount = bidirectionalDoubleCount,
                palindromeTripleCount = palindromeTripleCount,
                eloFrozen = entry.eloFrozen || !entry.isFairForElo,
                resigned = mySeat in entry.resignedSeats
            )
        }
        return PlayerAnalyticsEngine.compute(records)
    }

    fun computeAiLadderProgress(localPublicKeyHex: String): AiLadderProgress {
        val beaten = HashSet<Int>()
        for (entry in loadHistory()) {
            val mySeat = entry.playerIdsBySeat.entries.firstOrNull { it.value == localPublicKeyHex }?.key ?: continue
            if (entry.playerIdsBySeat.size <= 1) continue
            if (mySeat in entry.winningSeats) {
                for ((seat, pid) in entry.playerIdsBySeat) {
                    if (seat != mySeat && pid.startsWith("ai-tier-")) {
                        pid.removePrefix("ai-tier-").toIntOrNull()?.let { beaten += it }
                    }
                }
            }
        }
        return AiLadderProgress(beatenLevels = beaten)
    }

    fun loadAccessibilitySettings(): AccessibilitySettings {
        val file = File(rootDir, "accessibility_settings.json")
        if (!file.exists()) return AccessibilitySettings()
        return runCatching {
            val o = JSONObject(file.readText())
            val boardTheme = runCatching {
                BoardTheme.valueOf(o.optString("boardTheme", BoardTheme.CLASSIC_IVORY.name))
            }.getOrDefault(BoardTheme.CLASSIC_IVORY)
            val defaultTileTheme = when (boardTheme) {
                BoardTheme.WARM_WALNUT -> TileTheme.WARM_WOOD
                BoardTheme.MIDNIGHT_OBSIDIAN -> TileTheme.OCEAN_PORCELAIN
                else -> TileTheme.CLASSIC_IVORY
            }
            val tileTheme = if (o.has("tileTheme") && !o.isNull("tileTheme")) {
                runCatching {
                    TileTheme.valueOf(o.optString("tileTheme", defaultTileTheme.name))
                }.getOrDefault(defaultTileTheme)
            } else {
                defaultTileTheme
            }
            AccessibilitySettings(
                themePreference = runCatching {
                    ThemePreference.valueOf(o.optString("theme", ThemePreference.SYSTEM.name))
                }.getOrDefault(ThemePreference.SYSTEM),
                boardTheme = boardTheme,
                tileTheme = tileTheme,
                highContrast = o.optBoolean("highContrast", false),
                fontScaleMultiplier = o.optDouble("fontScale", 1.0).toFloat().coerceIn(1.0f, 1.8f),
                showZoomControls = o.optBoolean("showZoomControls", true),
                showStepHints = o.optBoolean("showStepHints", true),
                enableDragAndDrop = o.optBoolean("enableDragAndDrop", true),
                enableAiMessages = o.optBoolean("enableAiMessages", true),
                enableHaptics = o.optBoolean("enableHaptics", true),
                enableSoundEffects = o.optBoolean("enableSoundEffects", false),
                enableTurnNotifications = o.optBoolean("enableTurnNotifications", true),
                showTurnSummaryBanner = o.optBoolean("showTurnSummaryBanner", true),
                pauseForTurnRecap = o.optBoolean("pauseForTurnRecap", false),
                emphasizeLastMoveTiles = o.optBoolean("emphasizeLastMoveTiles", false),
                announceTurnsAloud = o.optBoolean("announceTurnsAloud", false),
                readingFont = runCatching {
                    ReadingFont.valueOf(o.optString("readingFont", ReadingFont.DEFAULT.name))
                }.getOrDefault(ReadingFont.DEFAULT),
                colorVisionPalette = runCatching {
                    ColorVisionPalette.valueOf(o.optString("colorVisionPalette", ColorVisionPalette.STANDARD.name))
                }.getOrDefault(ColorVisionPalette.STANDARD),
                showBonusPatterns = o.optBoolean("showBonusPatterns", false),
                showBoardCoordinates = o.optBoolean("showBoardCoordinates", false),
                reduceMotion = o.optBoolean("reduceMotion", false),
                confirmBeforePlay = o.optBoolean("confirmBeforePlay", false),
                keepScreenOn = o.optBoolean("keepScreenOn", false),
                leftHandedControls = o.optBoolean("leftHandedControls", false),
                speechRate = o.optDouble("speechRate", 1.0).toFloat().coerceIn(0.6f, 1.6f),
                showAccessibleNavigator = o.optBoolean("showAccessibleNavigator", false),
                largeTouchTargets = o.optBoolean("largeTouchTargets", false),
                tapTileFirstMode = o.optBoolean("tapTileFirstMode", false),
                distractionFreeHud = o.optBoolean("distractionFreeHud", false),
                visualAudioCues = o.optBoolean("visualAudioCues", false),
                soloTimerMultiplier = o.optDouble("soloTimerMultiplier", 1.0).toFloat().let { mult ->
                    when {
                        mult <= 0.01f -> 0f
                        mult < 1.25f -> 1.0f
                        mult < 1.75f -> 1.5f
                        else -> 2.0f
                    }
                },
                respectSystemAccessibility = o.optBoolean("respectSystemAccessibility", true),
                simplifiedTileFaces = o.optBoolean("simplifiedTileFaces", false),
                autoZoomToCursor = o.optBoolean("autoZoomToCursor", false),
                thickBoardGridlines = o.optBoolean("thickBoardGridlines", false),
                confirmPassAndSwap = o.optBoolean("confirmPassAndSwap", false),
                appLanguageCode = o.optString("appLanguage", "")
            )
        }.getOrDefault(AccessibilitySettings())
    }

    fun saveAccessibilitySettings(settings: AccessibilitySettings) {
        val file = File(rootDir, "accessibility_settings.json")
        val o = JSONObject().apply {
            put("theme", settings.themePreference.name)
            put("boardTheme", settings.boardTheme.name)
            put("tileTheme", settings.tileTheme.name)
            put("highContrast", settings.highContrast)
            put("fontScale", settings.fontScaleMultiplier.toDouble())
            put("showZoomControls", settings.showZoomControls)
            put("showStepHints", settings.showStepHints)
            put("enableDragAndDrop", settings.enableDragAndDrop)
            put("enableAiMessages", settings.enableAiMessages)
            put("enableHaptics", settings.enableHaptics)
            put("enableSoundEffects", settings.enableSoundEffects)
            put("enableTurnNotifications", settings.enableTurnNotifications)
            put("showTurnSummaryBanner", settings.showTurnSummaryBanner)
            put("pauseForTurnRecap", settings.pauseForTurnRecap)
            put("emphasizeLastMoveTiles", settings.emphasizeLastMoveTiles)
            put("announceTurnsAloud", settings.announceTurnsAloud)
            put("readingFont", settings.readingFont.name)
            put("colorVisionPalette", settings.colorVisionPalette.name)
            put("showBonusPatterns", settings.showBonusPatterns)
            put("showBoardCoordinates", settings.showBoardCoordinates)
            put("reduceMotion", settings.reduceMotion)
            put("confirmBeforePlay", settings.confirmBeforePlay)
            put("keepScreenOn", settings.keepScreenOn)
            put("leftHandedControls", settings.leftHandedControls)
            put("speechRate", settings.speechRate.toDouble())
            put("showAccessibleNavigator", settings.showAccessibleNavigator)
            put("largeTouchTargets", settings.largeTouchTargets)
            put("tapTileFirstMode", settings.tapTileFirstMode)
            put("distractionFreeHud", settings.distractionFreeHud)
            put("visualAudioCues", settings.visualAudioCues)
            put("soloTimerMultiplier", settings.soloTimerMultiplier.toDouble())
            put("respectSystemAccessibility", settings.respectSystemAccessibility)
            put("simplifiedTileFaces", settings.simplifiedTileFaces)
            put("autoZoomToCursor", settings.autoZoomToCursor)
            put("thickBoardGridlines", settings.thickBoardGridlines)
            put("confirmPassAndSwap", settings.confirmPassAndSwap)
            put("appLanguage", settings.appLanguageCode)
        }
        writeAtomic(file, o.toString(2))
    }

    // ---- Customizable Quick Play Defaults (Issue #53) ----

    fun loadQuickPlaySettings(): QuickPlaySettings {
        if (!quickPlayFile.exists()) return QuickPlaySettings()
        return runCatching {
            val o = JSONObject(quickPlayFile.readText())
            val clockMode = o.optString("clockMode", "").takeIf { it.isNotBlank() }?.let {
                runCatching { MatchClockMode.valueOf(it) }.getOrNull()
            }
            QuickPlaySettings(
                rulesetId = o.optString("rulesetId", Ruleset.CLASSIC_ID).ifBlank { Ruleset.CLASSIC_ID },
                languageCode = o.optString("languageCode", ""),
                aiTier = o.optInt("aiTier", 5).coerceIn(1, 12),
                aiStyle = runCatching { AiStyle.valueOf(o.optString("aiStyle", AiStyle.BALANCED.name)) }
                    .getOrDefault(AiStyle.BALANCED),
                opponentCount = o.optInt("opponentCount", 1).coerceIn(1, 3),
                boardSizeOverride = o.optInt("boardSizeOverride", 0).let { if (it == 0) 0 else it.coerceIn(4, 100) },
                clockModeOverride = clockMode,
                clockSecondsOverride = o.optInt("clockSecondsOverride", 0).coerceAtLeast(0)
            )
        }.getOrDefault(QuickPlaySettings())
    }

    fun saveQuickPlaySettings(settings: QuickPlaySettings) {
        val o = JSONObject().apply {
            put("rulesetId", settings.rulesetId)
            put("languageCode", settings.languageCode)
            put("aiTier", settings.aiTier.coerceIn(1, 12))
            put("aiStyle", settings.aiStyle.name)
            put("opponentCount", settings.opponentCount.coerceIn(1, 3))
            put("boardSizeOverride", settings.boardSizeOverride)
            settings.clockModeOverride?.let { put("clockMode", it.name) }
            put("clockSecondsOverride", settings.clockSecondsOverride)
        }
        writeAtomic(quickPlayFile, o.toString(2))
    }

    fun resetQuickPlaySettings(): QuickPlaySettings {
        val defaults = QuickPlaySettings()
        saveQuickPlaySettings(defaults)
        return defaults
    }

    // ---- Multi-Slot In-Progress Matches Persistence (Issue #56) ----

    private fun matchSlotFile(matchId: String): File {
        val safeName = matchId.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120).ifBlank { "match" }
        return File(activeMatchesDir, "$safeName.json")
    }

    fun saveInProgressMatch(snapshot: ActiveMatchSnapshot) {
        val state = snapshot.state
        if (state.status == MatchStatus.FINISHED || state.status == MatchStatus.ABORTED) {
            deleteInProgressMatch(state.matchId)
            return
        }
        activeMatchesDir.mkdirs()
        writeAtomic(matchSlotFile(state.matchId), encodeActiveMatchSnapshot(snapshot).toString())
    }

    private fun migrateLegacyActiveMatchIfNeeded() {
        if (!legacyActiveMatchFile.exists()) return
        val migrated = runCatching {
            val snap = decodeActiveMatchSnapshot(JSONObject(legacyActiveMatchFile.readText()))
            if (snap != null && snap.state.status != MatchStatus.FINISHED && snap.state.status != MatchStatus.ABORTED) {
                val existingSlot = matchSlotFile(snap.state.matchId)
                if (!existingSlot.exists()) {
                    saveInProgressMatch(snap)
                }
            }
            true
        }.getOrDefault(false)
        if (migrated) {
            try { legacyActiveMatchFile.delete() } catch (_: Throwable) {}
        }
    }

    fun loadInProgressMatches(localPlayerId: String? = null): List<ActiveMatchSnapshot> {
        migrateLegacyActiveMatchIfNeeded()
        if (!activeMatchesDir.exists()) return emptyList()
        val files = activeMatchesDir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return emptyList()
        val snapshots = files.mapNotNull { file ->
            runCatching { decodeActiveMatchSnapshot(JSONObject(file.readText())) }.getOrNull()
        }
        return if (localPlayerId != null) {
            snapshots.sortedWith(
                compareByDescending<ActiveMatchSnapshot> { it.hasHumanOpponent(localPlayerId) }
                    .thenByDescending { it.isLocalPlayersTurn(localPlayerId) }
                    .thenByDescending { it.savedEpochMs }
            )
        } else {
            snapshots.sortedByDescending { it.savedEpochMs }
        }
    }

    fun loadInProgressMatch(matchId: String): ActiveMatchSnapshot? {
        migrateLegacyActiveMatchIfNeeded()
        val direct = matchSlotFile(matchId)
        if (direct.exists()) {
            return runCatching { decodeActiveMatchSnapshot(JSONObject(direct.readText())) }.getOrNull()
        }
        return loadInProgressMatches().firstOrNull { it.state.matchId == matchId }
    }

    /** Returns true when no saved copy of [matchId] remains on disk (including legacy single-slot storage). */
    fun deleteInProgressMatch(matchId: String): Boolean {
        val direct = matchSlotFile(matchId)
        if (direct.exists()) {
            try { direct.delete() } catch (_: Throwable) {}
        }
        var legacySurvives = false
        if (legacyActiveMatchFile.exists()) {
            val legacyMatches = runCatching {
                decodeActiveMatchSnapshot(JSONObject(legacyActiveMatchFile.readText()))?.state?.matchId == matchId
            }.getOrDefault(false)
            if (legacyMatches) {
                try { legacyActiveMatchFile.delete() } catch (_: Throwable) {}
                legacySurvives = legacyActiveMatchFile.exists()
            }
        }
        return !direct.exists() && !legacySurvives
    }

    fun isAtSavedMatchCapacity(excludingMatchId: String? = null): Boolean {
        val current = loadInProgressMatches()
        if (excludingMatchId != null && current.any { it.state.matchId == excludingMatchId }) {
            return false
        }
        return current.size >= MAX_SAVED_IN_PROGRESS_MATCHES
    }

    fun saveActiveMatch(
        state: MatchState,
        remainingBagTiles: List<Tile>,
        initialBagTiles: List<Tile> = emptyList(),
        isReplay: Boolean = false,
        usedHints: Boolean = false,
        connectionModeName: String = "PASS_AND_PLAY",
        dailyIsoDate: String? = null,
        localRemoteSeatIndex: Int? = null
    ) {
        if (state.status == MatchStatus.FINISHED || state.status == MatchStatus.ABORTED) {
            deleteInProgressMatch(state.matchId)
            return
        }
        saveInProgressMatch(
            ActiveMatchSnapshot(
                state = state,
                remainingBagTiles = remainingBagTiles,
                savedEpochMs = System.currentTimeMillis(),
                initialBagTiles = initialBagTiles,
                isReplay = isReplay,
                usedHints = usedHints,
                connectionModeName = connectionModeName,
                dailyIsoDate = dailyIsoDate,
                localRemoteSeatIndex = localRemoteSeatIndex
            )
        )
    }

    fun loadActiveMatch(): ActiveMatchSnapshot? = loadInProgressMatches().firstOrNull()

    fun clearActiveMatch(matchId: String? = null) {
        if (matchId != null) {
            deleteInProgressMatch(matchId)
        } else {
            activeMatchesDir.listFiles()?.forEach { try { it.delete() } catch (_: Throwable) {} }
            if (legacyActiveMatchFile.exists()) {
                try { legacyActiveMatchFile.delete() } catch (_: Throwable) {}
            }
        }
    }

    // ---- Personal Word Bank (Issue #41) ----

    fun loadWordBank(): List<WordBankEntry> {
        if (!wordBankFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(wordBankFile.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                WordBankEntry(
                    word = o.getString("word"),
                    languageCode = o.optString("lang", "en"),
                    bestScore = o.optInt("bestScore", 0),
                    note = o.optString("note", ""),
                    addedEpochMs = o.optLong("added", 0L),
                    masteryLevel = o.optInt("mastery", 0).coerceIn(0, 5),
                    reviewCount = o.optInt("reviews", 0).coerceAtLeast(0),
                    nextReviewEpochMs = o.optLong("nextReview", 0L)
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveWordBank(entries: List<WordBankEntry>) {
        val arr = JSONArray().apply {
            entries.forEach { e ->
                put(JSONObject().apply {
                    put("word", e.word)
                    put("lang", e.languageCode)
                    put("bestScore", e.bestScore)
                    put("note", e.note)
                    put("added", e.addedEpochMs)
                    put("mastery", e.masteryLevel)
                    put("reviews", e.reviewCount)
                    put("nextReview", e.nextReviewEpochMs)
                })
            }
        }
        writeAtomic(wordBankFile, arr.toString(2))
    }

    // ---- Duplicate Mode Stats (Issue #39) ----

    fun loadDuplicateStats(): DuplicateMatchEngine.DuplicateStatsSummary {
        if (!duplicateStatsFile.exists()) return DuplicateMatchEngine.DuplicateStatsSummary()
        return runCatching { decodeDuplicateStats(JSONObject(duplicateStatsFile.readText())) }
            .getOrDefault(DuplicateMatchEngine.DuplicateStatsSummary())
    }

    private fun decodeDuplicateStats(o: JSONObject) = DuplicateMatchEngine.DuplicateStatsSummary(
        matchesCompleted = o.optInt("matchesCompleted", 0),
        bestEfficiencyPercent = o.optInt("bestEfficiencyPercent", 0),
        bestHumanScore = o.optInt("bestHumanScore", 0),
        totalRoundsPlayed = o.optInt("totalRoundsPlayed", 0)
    )

    fun recordDuplicateFinished(session: DuplicateMatchEngine.DuplicateSession): DuplicateMatchEngine.DuplicateStatsSummary {
        val next = loadDuplicateStats().recordFinishedSession(session)
        saveDuplicateStats(next)
        return next
    }

    private fun saveDuplicateStats(next: DuplicateMatchEngine.DuplicateStatsSummary) {
        val o = JSONObject().apply {
            put("matchesCompleted", next.matchesCompleted)
            put("bestEfficiencyPercent", next.bestEfficiencyPercent)
            put("bestHumanScore", next.bestHumanScore)
            put("totalRoundsPlayed", next.totalRoundsPlayed)
        }
        writeAtomic(duplicateStatsFile, o.toString(2))
    }

    // ---- First-Time Onboarding Flag (Issue #42) ----

    fun hasCompletedOnboarding(): Boolean {
        if (onboardingFile.exists()) {
            return runCatching { JSONObject(onboardingFile.readText()).optBoolean("done", false) }.getOrDefault(false)
        }
        // Returning users who already have match history skip onboarding automatically
        return loadHistory().isNotEmpty()
    }

    fun markOnboardingCompleted() {
        val o = JSONObject().apply {
            put("done", true)
            put("completedAt", System.currentTimeMillis())
        }
        writeAtomic(onboardingFile, o.toString(2))
    }

    fun loadDailyProgress(): DailyChallengeProgress {
        if (!dailyProgressFile.exists()) return DailyChallengeProgress()
        return runCatching {
            val o = JSONObject(dailyProgressFile.readText())
            val lastDate = o.optString("lastCompletedDate", "").takeIf { it.isNotBlank() }
            val dates = buildSet {
                o.optJSONArray("completedDates")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val d = arr.optString(i, "")
                        if (d.isNotBlank()) add(d)
                    }
                }
                if (lastDate != null) add(lastDate)
            }
            val puzzleStars = LinkedHashMap<String, Int>()
            o.optJSONObject("puzzleStars")?.let { ps ->
                ps.keys().forEach { k -> puzzleStars[k] = ps.optInt(k, 0).coerceIn(0, 3) }
            }
            val puzzleScores = LinkedHashMap<String, Int>()
            o.optJSONObject("puzzleScores")?.let { psc ->
                psc.keys().forEach { k -> puzzleScores[k] = psc.optInt(k, 0).coerceAtLeast(0) }
            }
            val gridlockStars = LinkedHashMap<String, Int>()
            o.optJSONObject("gridlockStars")?.let { gs ->
                gs.keys().forEach { k -> gridlockStars[k] = gs.optInt(k, 0).coerceIn(0, 3) }
            }
            val gridlockScores = LinkedHashMap<String, Int>()
            o.optJSONObject("gridlockScores")?.let { gsc ->
                gsc.keys().forEach { k -> gridlockScores[k] = gsc.optInt(k, 0).coerceAtLeast(0) }
            }
            val gridlockWords = LinkedHashMap<String, Int>()
            o.optJSONObject("gridlockWords")?.let { gw ->
                gw.keys().forEach { k -> gridlockWords[k] = gw.optInt(k, 0).coerceAtLeast(0) }
            }
            val bridgeStars = LinkedHashMap<String, Int>()
            o.optJSONObject("bridgeStars")?.let { bs ->
                bs.keys().forEach { k -> bridgeStars[k] = bs.optInt(k, 0).coerceIn(0, 3) }
            }
            val bridgeScores = LinkedHashMap<String, Int>()
            o.optJSONObject("bridgeScores")?.let { bsc ->
                bsc.keys().forEach { k -> bridgeScores[k] = bsc.optInt(k, 0).coerceAtLeast(0) }
            }
            val boardClearStars = LinkedHashMap<String, Int>()
            o.optJSONObject("boardClearStars")?.let { cs ->
                cs.keys().forEach { k -> boardClearStars[k] = cs.optInt(k, 0).coerceIn(0, 3) }
            }
            val boardClearScores = LinkedHashMap<String, Int>()
            o.optJSONObject("boardClearScores")?.let { csc ->
                csc.keys().forEach { k -> boardClearScores[k] = csc.optInt(k, 0).coerceAtLeast(0) }
            }
            DailyChallengeProgress(
                lastCompletedDate = lastDate,
                completedDates = dates,
                bestDailyScore = o.optInt("bestDailyScore", 0),
                solitaireBestScore = o.optInt("solitaireBestScore", 0),
                puzzleStarsByDate = puzzleStars,
                puzzleBestScoreByDate = puzzleScores,
                blitzBestScore = o.optInt("blitzBestScore", 0),
                gridlockStarsByDate = gridlockStars,
                gridlockBestScoreByDate = gridlockScores,
                gridlockBestWordsByDate = gridlockWords,
                bridgeStarsByDate = bridgeStars,
                bridgeBestScoreByDate = bridgeScores,
                boardClearStarsByDate = boardClearStars,
                boardClearBestScoreByDate = boardClearScores,
                clearBagBestTurns = o.optInt("clearBagBestTurns", 0),
                clearBagBestScore = o.optInt("clearBagBestScore", 0),
                hintedDates = decodeDates(o, "hintedDates"),
                solitaireBestHintFreeScore = decodeSolitaireBestHintFree(o),
                puzzleRetriedDates = decodeDates(o, "puzzleRetried")
            )
        }.getOrDefault(DailyChallengeProgress())
    }

    private fun decodeDates(o: JSONObject, key: String): Set<String> {
        val arr = o.optJSONArray(key) ?: return emptySet()
        return (0 until arr.length()).map { arr.optString(it, "") }.filter { it.isNotBlank() }.toSet()
    }

    /** Scores saved before hints were told apart keep counting. */
    private fun decodeSolitaireBestHintFree(o: JSONObject): Int =
        o.optInt("solitaireBestHintFree", o.optInt("solitaireBestScore", 0))

    /** A date counts for achievements once its Daily Match has been finished without the player's hints. */
    fun recordDailyCompletion(isoDate: String, score: Int, tookHint: Boolean = false): DailyChallengeProgress {
        val cur = loadDailyProgress()
        val updated = cur.copy(
            lastCompletedDate = isoDate,
            completedDates = cur.completedDates + isoDate,
            hintedDates = when {
                !tookHint -> cur.hintedDates - isoDate
                isoDate in cur.completedDates -> cur.hintedDates
                else -> cur.hintedDates + isoDate
            },
            bestDailyScore = maxOf(cur.bestDailyScore, score)
        )
        saveDailyProgress(updated)
        return updated
    }

    /** Every valid play is answered with the best one, so only the first play of a date can earn the achievement. */
    fun recordDailyPuzzleAttempt(isoDate: String, score: Int, stars: Int): DailyChallengeProgress {
        val cur = loadDailyProgress()
        val prevStars = cur.puzzleStarsByDate[isoDate] ?: 0
        val prevScore = cur.puzzleBestScoreByDate[isoDate] ?: 0
        val updated = cur.copy(
            puzzleStarsByDate = cur.puzzleStarsByDate + (isoDate to maxOf(prevStars, stars.coerceIn(0, 3))),
            puzzleBestScoreByDate = cur.puzzleBestScoreByDate + (isoDate to maxOf(prevScore, score.coerceAtLeast(0))),
            puzzleRetriedDates = if (isoDate in cur.puzzleStarsByDate && prevStars < 3 && stars >= 3) {
                cur.puzzleRetriedDates + isoDate
            } else {
                cur.puzzleRetriedDates
            }
        )
        saveDailyProgress(updated)
        return updated
    }

    fun recordGridlockAttempt(isoDate: String, score: Int, wordCount: Int, stars: Int): DailyChallengeProgress {
        val cur = loadDailyProgress()
        val prevStars = cur.gridlockStarsByDate[isoDate] ?: 0
        val prevScore = cur.gridlockBestScoreByDate[isoDate] ?: 0
        val prevWords = cur.gridlockBestWordsByDate[isoDate] ?: 0
        val updated = cur.copy(
            gridlockStarsByDate = cur.gridlockStarsByDate + (isoDate to maxOf(prevStars, stars.coerceIn(0, 3))),
            gridlockBestScoreByDate = cur.gridlockBestScoreByDate + (isoDate to maxOf(prevScore, score.coerceAtLeast(0))),
            gridlockBestWordsByDate = cur.gridlockBestWordsByDate + (isoDate to maxOf(prevWords, wordCount.coerceAtLeast(0)))
        )
        saveDailyProgress(updated)
        return updated
    }

    fun recordSolitaireScore(score: Int, tookHint: Boolean = false): DailyChallengeProgress {
        val cur = loadDailyProgress()
        val updated = cur.copy(
            solitaireBestScore = maxOf(cur.solitaireBestScore, score),
            solitaireBestHintFreeScore = if (tookHint) cur.solitaireBestHintFreeScore else maxOf(cur.solitaireBestHintFreeScore, score)
        )
        saveDailyProgress(updated)
        return updated
    }

    fun recordBlitzScore(score: Int): DailyChallengeProgress {
        val cur = loadDailyProgress()
        val updated = cur.copy(blitzBestScore = maxOf(cur.blitzBestScore, score.coerceAtLeast(0)))
        saveDailyProgress(updated)
        return updated
    }

    fun recordBridgeAttempt(isoDate: String, score: Int, stars: Int): DailyChallengeProgress {
        val cur = loadDailyProgress()
        val prevStars = cur.bridgeStarsByDate[isoDate] ?: 0
        val prevScore = cur.bridgeBestScoreByDate[isoDate] ?: 0
        val updated = cur.copy(
            bridgeStarsByDate = cur.bridgeStarsByDate + (isoDate to maxOf(prevStars, stars.coerceIn(0, 3))),
            bridgeBestScoreByDate = cur.bridgeBestScoreByDate + (isoDate to maxOf(prevScore, score.coerceAtLeast(0)))
        )
        saveDailyProgress(updated)
        return updated
    }

    fun recordBoardClearAttempt(isoDate: String, score: Int, stars: Int): DailyChallengeProgress {
        val cur = loadDailyProgress()
        val prevStars = cur.boardClearStarsByDate[isoDate] ?: 0
        val prevScore = cur.boardClearBestScoreByDate[isoDate] ?: 0
        val updated = cur.copy(
            boardClearStarsByDate = cur.boardClearStarsByDate + (isoDate to maxOf(prevStars, stars.coerceIn(0, 3))),
            boardClearBestScoreByDate = cur.boardClearBestScoreByDate + (isoDate to maxOf(prevScore, score.coerceAtLeast(0)))
        )
        saveDailyProgress(updated)
        return updated
    }

    fun recordClearBagAttempt(score: Int, turns: Int, cleared: Boolean): DailyChallengeProgress {
        val cur = loadDailyProgress()
        val bestTurns = if (cleared && turns > 0) {
            if (cur.clearBagBestTurns <= 0) turns else minOf(cur.clearBagBestTurns, turns)
        } else {
            cur.clearBagBestTurns
        }
        val updated = cur.copy(
            clearBagBestTurns = bestTurns,
            clearBagBestScore = maxOf(cur.clearBagBestScore, score.coerceAtLeast(0))
        )
        saveDailyProgress(updated)
        return updated
    }

    private fun saveDailyProgress(progress: DailyChallengeProgress) {
        val o = JSONObject().apply {
            progress.lastCompletedDate?.let { put("lastCompletedDate", it) }
            put("completedDates", JSONArray(progress.completedDates.sorted()))
            put("bestDailyScore", progress.bestDailyScore)
            put("solitaireBestScore", progress.solitaireBestScore)
            put("solitaireBestHintFree", progress.solitaireBestHintFreeScore)
            if (progress.hintedDates.isNotEmpty()) put("hintedDates", JSONArray(progress.hintedDates.sorted()))
            if (progress.puzzleRetriedDates.isNotEmpty()) put("puzzleRetried", JSONArray(progress.puzzleRetriedDates.sorted()))
            put("blitzBestScore", progress.blitzBestScore)
            put("clearBagBestTurns", progress.clearBagBestTurns)
            put("clearBagBestScore", progress.clearBagBestScore)
            if (progress.puzzleStarsByDate.isNotEmpty()) {
                put("puzzleStars", JSONObject().apply {
                    progress.puzzleStarsByDate.forEach { (d, s) -> put(d, s) }
                })
            }
            if (progress.puzzleBestScoreByDate.isNotEmpty()) {
                put("puzzleScores", JSONObject().apply {
                    progress.puzzleBestScoreByDate.forEach { (d, s) -> put(d, s) }
                })
            }
            if (progress.gridlockStarsByDate.isNotEmpty()) {
                put("gridlockStars", JSONObject().apply {
                    progress.gridlockStarsByDate.forEach { (d, s) -> put(d, s) }
                })
            }
            if (progress.gridlockBestScoreByDate.isNotEmpty()) {
                put("gridlockScores", JSONObject().apply {
                    progress.gridlockBestScoreByDate.forEach { (d, s) -> put(d, s) }
                })
            }
            if (progress.gridlockBestWordsByDate.isNotEmpty()) {
                put("gridlockWords", JSONObject().apply {
                    progress.gridlockBestWordsByDate.forEach { (d, w) -> put(d, w) }
                })
            }
            if (progress.bridgeStarsByDate.isNotEmpty()) {
                put("bridgeStars", JSONObject().apply {
                    progress.bridgeStarsByDate.forEach { (d, s) -> put(d, s) }
                })
            }
            if (progress.bridgeBestScoreByDate.isNotEmpty()) {
                put("bridgeScores", JSONObject().apply {
                    progress.bridgeBestScoreByDate.forEach { (d, s) -> put(d, s) }
                })
            }
            if (progress.boardClearStarsByDate.isNotEmpty()) {
                put("boardClearStars", JSONObject().apply {
                    progress.boardClearStarsByDate.forEach { (d, s) -> put(d, s) }
                })
            }
            if (progress.boardClearBestScoreByDate.isNotEmpty()) {
                put("boardClearScores", JSONObject().apply {
                    progress.boardClearBestScoreByDate.forEach { (d, s) -> put(d, s) }
                })
            }
        }
        writeAtomic(dailyProgressFile, o.toString(2))
    }

    private data class StoredAchievementsRecord(
        val stats: AchievementStatsSnapshot = AchievementStatsSnapshot(),
        val unlockedAtById: Map<AchievementId, Long> = emptyMap(),
        val processedMatchIds: Set<String> = emptySet(),
        /** Keys of recent per-turn updates already counted, so a retried one isn't counted twice. */
        val appliedUpdateKeys: List<String> = emptyList(),
        /** Matches in which this phone's player took a hint, so they count for no achievement. */
        val hintedMatchIds: Set<String> = emptySet()
    )

    /** Matches in which this phone's player took a hint; see [markHintTaken]. */
    fun loadHintedMatchIds(): Set<String> {
        if (!achievementsFile.exists()) return emptySet()
        return runCatching { decodeHintedMatchIds(JSONObject(achievementsFile.readText())) }.getOrDefault(emptySet())
    }

    private fun decodeHintedMatchIds(o: JSONObject): Set<String> {
        val arr = o.optJSONArray("hintedMatches") ?: return emptySet()
        return (0 until arr.length()).map { arr.optString(it, "") }.filter { it.isNotBlank() }.toCollection(LinkedHashSet())
    }

    /**
     * Notes that this phone's player took a hint in [matchId], so the match counts for no achievement. Kept by
     * match, so it still holds after the game is saved and reopened, goes back and forth as turn links, or
     * moves to an online room.
     */
    fun markHintTaken(localPlayerId: String, matchId: String): Set<String> {
        val record = loadOrBackfillAchievementRecord(localPlayerId)
        if (matchId in record.hintedMatchIds) return record.hintedMatchIds
        val updated = record.copy(hintedMatchIds = record.hintedMatchIds + matchId)
        saveAchievementsRecord(updated)
        return updated.hintedMatchIds
    }

    private fun loadOrBackfillAchievementRecord(localPlayerId: String): StoredAchievementsRecord {
        if (achievementsFile.exists()) {
            val loaded = runCatching { decodeAchievementsRecord(JSONObject(achievementsFile.readText())) }.getOrNull()
            if (loaded != null) return loaded
        }
        // First-time backfill from existing match history, daily progress, and saved custom rulesets
        val history = loadHistory()
        val daily = loadDailyProgress()
        val customRulesetCount = loadRulesets().count { !it.isBuiltIn }
        var matchesPlayed = 0
        var matchesWon = 0
        var totalWords = 0
        var totalPoints = 0
        var maxWordScore = 0
        var bingos = 0
        var maxAiBeaten = 0
        var wrappedMatches = 0
        var bestSolitaire = daily.solitaireBestHintFreeScore
        var reverseWords = 0
        var bidirectionalDoubles = 0
        var palindromeTriples = 0
        val processedIds = LinkedHashSet<String>()

        for (entry in history) {
            val mySeat = entry.playerIdsBySeat.entries.firstOrNull { it.value == localPlayerId }?.key ?: continue
            processedIds += entry.matchId
            if (entry.ownerUsedHints) continue
            matchesPlayed++
            val myScore = (entry.finalScores[mySeat] ?: 0).coerceAtLeast(0)
            totalPoints += myScore
            if (entry.playerIdsBySeat.size == 1) {
                bestSolitaire = maxOf(bestSolitaire, myScore)
            } else {
                if (mySeat in entry.winningSeats) {
                    matchesWon++
                    for ((seat, pid) in entry.playerIdsBySeat) {
                        if (seat != mySeat && pid.startsWith("ai-tier-")) {
                            val tier = pid.removePrefix("ai-tier-").toIntOrNull() ?: 0
                            if (tier > maxAiBeaten) maxAiBeaten = tier
                        }
                    }
                }
            }
            if (entry.topologyLabel.contains("Torus", ignoreCase = true) ||
                entry.topologyLabel.contains("Wrap", ignoreCase = true) ||
                entry.topologyLabel.contains("Cylinder", ignoreCase = true)
            ) {
                wrappedMatches++
            }
            for (rec in entry.playTurnRecords) {
                if (rec.seatIndex != mySeat) continue
                val play = rec.action as? TurnAction.PlayWords ?: continue
                totalWords += rec.formedWords.size
                for (fw in rec.formedWords) {
                    if (fw.score > maxWordScore) maxWordScore = fw.score
                    if (fw.isReversed) reverseWords++
                    when (fw.bidirectionalBonus) {
                        BidirectionalWordBonus.BIDIRECTIONAL_DOUBLE -> bidirectionalDoubles++
                        BidirectionalWordBonus.PALINDROME_TRIPLE -> palindromeTriples++
                        BidirectionalWordBonus.NONE -> Unit
                    }
                }
                if (entry.fullRackBonus > 0 && play.placements.size >= entry.rackSize) {
                    bingos++
                }
            }
        }

        val stats = AchievementStatsSnapshot(
            matchesPlayed = matchesPlayed,
            matchesWon = matchesWon,
            totalWordsPlayed = totalWords,
            totalPointsScored = totalPoints,
            maxSingleWordScore = maxWordScore,
            fullRackBingos = bingos,
            maxAiTierBeaten = maxAiBeaten,
            dailyChallengesCompleted = daily.totalCompletedHintFree,
            bestSolitaireScore = bestSolitaire,
            wrappedBoardMatches = wrappedMatches,
            customRulesetsCreated = customRulesetCount,
            languagesPlayed = if (matchesPlayed > 0) setOf("en") else emptySet(),
            reverseWordsPlayed = reverseWords,
            bidirectionalDoubleWordsPlayed = bidirectionalDoubles,
            palindromeTripleWordsPlayed = palindromeTriples
        )
        val eval = AchievementEngine.evaluate(stats)
        val record = StoredAchievementsRecord(
            stats = stats,
            unlockedAtById = eval.updatedUnlockMap,
            processedMatchIds = processedIds
        )
        saveAchievementsRecord(record)
        return record
    }

    fun loadAchievements(localPlayerId: String): AchievementEngine.EvaluationResult {
        val record = loadOrBackfillAchievementRecord(localPlayerId)
        val daily = loadDailyProgress()
        val customCount = loadRulesets().count { !it.isBuiltIn }
        val hintFreeBest = computeAnalytics(localPlayerId).bestHintFreeWinStreak
        val imp = loadItemUnlockProgress()
        val dailyAnyTotal = daily.totalCompletedHintFree +
            daily.gridlockStarsByDate.count { it.value >= 1 } +
            daily.bridgeStarsByDate.count { it.value >= 1 } +
            daily.boardClearStarsByDate.count { it.value >= 1 } +
            daily.puzzleStarsByDate.count { it.value >= 1 }
        val mergedStats = record.stats.copy(
            maxSingleWordScore = maxOf(record.stats.maxSingleWordScore, imp.bestSingleWordScore),
            dailyChallengesCompleted = maxOf(record.stats.dailyChallengesCompleted, daily.totalCompletedHintFree),
            bestSolitaireScore = maxOf(record.stats.bestSolitaireScore, daily.solitaireBestHintFreeScore),
            customRulesetsCreated = maxOf(record.stats.customRulesetsCreated, customCount),
            bestHintFreeWinStreak = maxOf(record.stats.bestHintFreeWinStreak, hintFreeBest),
            longestWordLength = maxOf(record.stats.longestWordLength, imp.longestWordLength),
            maxWordsInSinglePlay = maxOf(record.stats.maxWordsInSinglePlay, imp.maxWordsInSinglePlay),
            palindromesPlayed = maxOf(record.stats.palindromesPlayed, imp.palindromesPlayed),
            grid2x2Count = maxOf(record.stats.grid2x2Count, imp.grid2x2Count),
            grid3x3Count = maxOf(record.stats.grid3x3Count, imp.grid3x3Count),
            doubleLetterWordsPlayed = maxOf(record.stats.doubleLetterWordsPlayed, imp.doubleLetterWordsPlayed),
            highValueTileWordsPlayed = maxOf(record.stats.highValueTileWordsPlayed, imp.highValueTileWordsPlayed),
            edgeTilesPlayed = maxOf(record.stats.edgeTilesPlayed, imp.edgeTilesPlayed),
            cornerTilesPlayed = maxOf(record.stats.cornerTilesPlayed, imp.cornerTilesPlayed),
            itemDropsClaimed = maxOf(record.stats.itemDropsClaimed, imp.itemDropsClaimed),
            stackedTilesPlayed = maxOf(record.stats.stackedTilesPlayed, imp.stackedTilesPlayed),
            playedTargetWords = record.stats.playedTargetWords + imp.playedTargetWords,
            dailyAnyCompleted = maxOf(record.stats.dailyAnyCompleted, dailyAnyTotal),
            gridlockCompleted = maxOf(record.stats.gridlockCompleted, daily.gridlockStarsByDate.count { it.value >= 1 }),
            gridlockThreeStars = maxOf(record.stats.gridlockThreeStars, daily.gridlockStarsByDate.count { it.value >= 3 }),
            bridgeConnectedCount = maxOf(record.stats.bridgeConnectedCount, daily.bridgeStarsByDate.count { it.value >= 1 }),
            boardClearPerfectCount = maxOf(record.stats.boardClearPerfectCount, daily.boardClearStarsByDate.count { it.value >= 3 }),
            clearBagClearedCount = maxOf(record.stats.clearBagClearedCount, if (daily.clearBagBestTurns > 0) 1 else 0),
            bestSpeedBlitzScore = maxOf(record.stats.bestSpeedBlitzScore, daily.blitzBestScore),
            dailyPuzzleThreeStars = maxOf(record.stats.dailyPuzzleThreeStars, daily.firstTryThreeStarPuzzles)
        )
        val eval = AchievementEngine.evaluate(mergedStats, record.unlockedAtById)
        if (mergedStats != record.stats || eval.updatedUnlockMap != record.unlockedAtById) {
            saveAchievementsRecord(
                record.copy(stats = mergedStats, unlockedAtById = eval.updatedUnlockMap)
            )
        }
        return eval
    }

    fun recordMatchForAchievements(
        state: MatchState,
        localPlayerId: String,
        dailyProgress: DailyChallengeProgress,
        customRulesetCount: Int,
        isWord: ((String) -> Boolean)? = null
    ): AchievementEngine.EvaluationResult {
        val record = loadOrBackfillAchievementRecord(localPlayerId)
        val alreadyProcessed = state.matchId in record.processedMatchIds
        val hintFreeBest = computeAnalytics(localPlayerId).bestHintFreeWinStreak
        val updatedStats = (if (alreadyProcessed) {
            record.stats.copy(
                dailyChallengesCompleted = maxOf(record.stats.dailyChallengesCompleted, dailyProgress.totalCompletedHintFree),
                bestSolitaireScore = maxOf(record.stats.bestSolitaireScore, dailyProgress.solitaireBestHintFreeScore),
                customRulesetsCreated = maxOf(record.stats.customRulesetsCreated, customRulesetCount)
            )
        } else {
            val contribution = AchievementEngine.extractMatchContribution(
                state, localPlayerId, tookHint = state.matchId in record.hintedMatchIds, isWord = isWord
            )
            AchievementEngine.applyMatchContribution(
                current = record.stats,
                contribution = contribution,
                dailyChallengesCompleted = dailyProgress.totalCompletedHintFree,
                solitaireBestScore = dailyProgress.solitaireBestHintFreeScore,
                customRulesetsCount = customRulesetCount
            )
        }).let { st ->
            st.copy(bestHintFreeWinStreak = maxOf(st.bestHintFreeWinStreak, hintFreeBest))
        }
        val eval = AchievementEngine.evaluate(updatedStats, record.unlockedAtById)
        val nextProcessed = if (alreadyProcessed) record.processedMatchIds else record.processedMatchIds + state.matchId
        saveAchievementsRecord(
            record.copy(
                stats = updatedStats,
                unlockedAtById = eval.updatedUnlockMap,
                processedMatchIds = nextProcessed
            )
        )
        return eval
    }

    fun recordItemModeActivityForAchievements(
        localPlayerId: String,
        observation: com.competitivewords.core.engine.PlayUnlockObservation? = null,
        wordsPlayedDelta: Int = 0,
        pointsDelta: Int = 0,
        fullRackBingosDelta: Int = 0,
        itemDropsClaimedDelta: Int = 0,
        stackedTilesPlayedDelta: Int = 0,
        matchesPlayedDelta: Int = 0,
        matchesWonDelta: Int = 0,
        highestAiTierBeaten: Int = 0,
        /**
         * Identifies this update. One that was already written (say, a retry after a write that committed
         * but then reported a failure) is not counted again.
         */
        updateKey: String? = null
    ): AchievementEngine.EvaluationResult {
        val record = loadOrBackfillAchievementRecord(localPlayerId)
        if (updateKey != null && updateKey in record.appliedUpdateKeys) {
            return AchievementEngine.evaluate(record.stats, record.unlockedAtById)
        }
        val updatedStats = AchievementEngine.applyPlayObservation(
            current = record.stats,
            observation = observation,
            wordsPlayedDelta = wordsPlayedDelta,
            pointsDelta = pointsDelta,
            fullRackBingosDelta = fullRackBingosDelta,
            itemDropsClaimedDelta = itemDropsClaimedDelta,
            stackedTilesPlayedDelta = stackedTilesPlayedDelta,
            matchesPlayedDelta = matchesPlayedDelta,
            matchesWonDelta = matchesWonDelta,
            highestAiTierBeaten = highestAiTierBeaten
        )
        val eval = AchievementEngine.evaluate(updatedStats, record.unlockedAtById)
        if (updatedStats != record.stats || eval.updatedUnlockMap != record.unlockedAtById || updateKey != null) {
            saveAchievementsRecord(
                record.copy(
                    stats = updatedStats,
                    unlockedAtById = eval.updatedUnlockMap,
                    appliedUpdateKeys = if (updateKey != null) {
                        (record.appliedUpdateKeys + updateKey).takeLast(MAX_APPLIED_ACHIEVEMENT_UPDATES)
                    } else {
                        record.appliedUpdateKeys
                    }
                )
            )
        }
        return eval
    }

    fun syncCustomRulesetAchievements(
        localPlayerId: String,
        customRulesetCount: Int
    ): AchievementEngine.EvaluationResult = updateAchievementStats(localPlayerId) { s ->
        s.copy(customRulesetsCreated = maxOf(s.customRulesetsCreated, customRulesetCount))
    }

    fun updateAchievementStats(
        localPlayerId: String,
        transform: (AchievementStatsSnapshot) -> AchievementStatsSnapshot
    ): AchievementEngine.EvaluationResult {
        val record = loadOrBackfillAchievementRecord(localPlayerId)
        val updatedStats = transform(record.stats)
        val eval = AchievementEngine.evaluate(updatedStats, record.unlockedAtById)
        if (updatedStats != record.stats || eval.updatedUnlockMap != record.unlockedAtById) {
            saveAchievementsRecord(
                record.copy(stats = updatedStats, unlockedAtById = eval.updatedUnlockMap)
            )
        }
        return eval
    }

    private fun saveAchievementsRecord(record: StoredAchievementsRecord) {
        val s = record.stats
        val o = JSONObject().apply {
            put("matchesPlayed", s.matchesPlayed)
            put("matchesWon", s.matchesWon)
            put("totalWordsPlayed", s.totalWordsPlayed)
            put("totalPointsScored", s.totalPointsScored)
            put("maxSingleWordScore", s.maxSingleWordScore)
            put("fullRackBingos", s.fullRackBingos)
            put("maxAiTierBeaten", s.maxAiTierBeaten)
            put("dailyChallengesCompleted", s.dailyChallengesCompleted)
            put("bestSolitaireScore", s.bestSolitaireScore)
            put("wrappedBoardMatches", s.wrappedBoardMatches)
            put("customRulesetsCreated", s.customRulesetsCreated)
            put("languagesPlayed", JSONArray(s.languagesPlayed.sorted()))
            put("reverseWordsPlayed", s.reverseWordsPlayed)
            put("bidirectionalDoubleWordsPlayed", s.bidirectionalDoubleWordsPlayed)
            put("palindromeTripleWordsPlayed", s.palindromeTripleWordsPlayed)
            put("bestHintFreeWinStreak", s.bestHintFreeWinStreak)
            put("longestWordLength", s.longestWordLength)
            put("maxWordsInSinglePlay", s.maxWordsInSinglePlay)
            put("palindromesPlayed", s.palindromesPlayed)
            put("grid2x2Count", s.grid2x2Count)
            put("grid3x3Count", s.grid3x3Count)
            put("doubleLetterWordsPlayed", s.doubleLetterWordsPlayed)
            put("highValueTileWordsPlayed", s.highValueTileWordsPlayed)
            put("edgeTilesPlayed", s.edgeTilesPlayed)
            put("cornerTilesPlayed", s.cornerTilesPlayed)
            put("itemDropsClaimed", s.itemDropsClaimed)
            put("stackedTilesPlayed", s.stackedTilesPlayed)
            put("playedTargetWords", JSONArray(s.playedTargetWords.sorted()))
            put("specialModesPlayed", JSONArray(s.specialModesPlayed.sorted()))
            put("territoryWins", s.territoryWins)
            put("bestTerritoryCluster", s.bestTerritoryCluster)
            put("draftWins", s.draftWins)
            put("bombsDefusedTotal", s.bombsDefusedTotal)
            put("bombWins", s.bombWins)
            put("coopVictories", s.coopVictories)
            put("coopTilesGifted", s.coopTilesGifted)
            put("kothWins", s.kothWins)
            put("shiftyMatchesPlayed", s.shiftyMatchesPlayed)
            put("growingMatchesPlayed", s.growingMatchesPlayed)
            put("ffaMatchesPlayed", s.ffaMatchesPlayed)
            put("wordLookupsUsed", s.wordLookupsUsed)
            put("puzzlesExported", s.puzzlesExported)
            put("themeCustomizedCount", s.themeCustomizedCount)
            put("dailyAnyCompleted", s.dailyAnyCompleted)
            put("gridlockCompleted", s.gridlockCompleted)
            put("gridlockThreeStars", s.gridlockThreeStars)
            put("bridgeConnectedCount", s.bridgeConnectedCount)
            put("boardClearPerfectCount", s.boardClearPerfectCount)
            put("clearBagClearedCount", s.clearBagClearedCount)
            put("bestSpeedBlitzScore", s.bestSpeedBlitzScore)
            put("dailyPuzzleThreeStars", s.dailyPuzzleThreeStars)
            put("unlocked", JSONObject().apply {
                record.unlockedAtById.forEach { (id, ts) -> put(id.name, ts) }
            })
            put("processedMatches", JSONArray(record.processedMatchIds.toList().takeLast(500)))
            put("appliedUpdates", JSONArray(record.appliedUpdateKeys.takeLast(MAX_APPLIED_ACHIEVEMENT_UPDATES)))
            put("hintedMatches", JSONArray(record.hintedMatchIds.toList().takeLast(500)))
        }
        writeAtomic(achievementsFile, o.toString(2))
    }

    private fun decodeAchievementsRecord(o: JSONObject): StoredAchievementsRecord {
        val langs = buildSet {
            val arr = o.optJSONArray("languagesPlayed") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val code = arr.optString(i, "")
                if (code.isNotBlank()) add(code)
            }
        }
        val targetWords = buildSet {
            val arr = o.optJSONArray("playedTargetWords") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val w = arr.optString(i, "").trim().uppercase()
                if (w.isNotEmpty()) add(w)
            }
        }
        val specialModes = buildSet {
            val arr = o.optJSONArray("specialModesPlayed") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val m = arr.optString(i, "").trim()
                if (m.isNotEmpty()) add(m)
            }
        }
        val unlocks = LinkedHashMap<AchievementId, Long>()
        o.optJSONObject("unlocked")?.let { uo ->
            uo.keys().forEach { key ->
                val canonicalKey = if (key == "DAILY_STREAK_7") AchievementId.DAILY_CHALLENGES_7.name else key
                runCatching { AchievementId.valueOf(canonicalKey) }.getOrNull()?.let { id ->
                    val ts = uo.optLong(key, 0L)
                    val prev = unlocks[id]
                    if (prev == null || (ts > 0L && (prev == 0L || ts < prev))) {
                        unlocks[id] = ts
                    }
                }
            }
        }
        val processed = buildSet {
            val arr = o.optJSONArray("processedMatches") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val id = arr.optString(i, "")
                if (id.isNotBlank()) add(id)
            }
        }
        val stats = AchievementStatsSnapshot(
            matchesPlayed = o.optInt("matchesPlayed", 0),
            matchesWon = o.optInt("matchesWon", 0),
            totalWordsPlayed = o.optInt("totalWordsPlayed", 0),
            totalPointsScored = o.optInt("totalPointsScored", 0),
            maxSingleWordScore = o.optInt("maxSingleWordScore", 0),
            fullRackBingos = o.optInt("fullRackBingos", 0),
            maxAiTierBeaten = o.optInt("maxAiTierBeaten", 0),
            dailyChallengesCompleted = o.optInt("dailyChallengesCompleted", 0),
            bestSolitaireScore = o.optInt("bestSolitaireScore", 0),
            wrappedBoardMatches = o.optInt("wrappedBoardMatches", 0),
            customRulesetsCreated = o.optInt("customRulesetsCreated", 0),
            languagesPlayed = langs,
            reverseWordsPlayed = o.optInt("reverseWordsPlayed", 0),
            bidirectionalDoubleWordsPlayed = o.optInt("bidirectionalDoubleWordsPlayed", 0),
            palindromeTripleWordsPlayed = o.optInt("palindromeTripleWordsPlayed", 0),
            bestHintFreeWinStreak = o.optInt("bestHintFreeWinStreak", 0),
            longestWordLength = o.optInt("longestWordLength", 0),
            maxWordsInSinglePlay = o.optInt("maxWordsInSinglePlay", 0),
            palindromesPlayed = o.optInt("palindromesPlayed", 0),
            grid2x2Count = o.optInt("grid2x2Count", 0),
            grid3x3Count = o.optInt("grid3x3Count", 0),
            doubleLetterWordsPlayed = o.optInt("doubleLetterWordsPlayed", 0),
            highValueTileWordsPlayed = o.optInt("highValueTileWordsPlayed", 0),
            edgeTilesPlayed = o.optInt("edgeTilesPlayed", 0),
            cornerTilesPlayed = o.optInt("cornerTilesPlayed", 0),
            itemDropsClaimed = o.optInt("itemDropsClaimed", 0),
            stackedTilesPlayed = o.optInt("stackedTilesPlayed", 0),
            playedTargetWords = targetWords,
            specialModesPlayed = specialModes,
            territoryWins = o.optInt("territoryWins", 0),
            bestTerritoryCluster = o.optInt("bestTerritoryCluster", 0),
            draftWins = o.optInt("draftWins", 0),
            bombsDefusedTotal = o.optInt("bombsDefusedTotal", 0),
            bombWins = o.optInt("bombWins", 0),
            coopVictories = o.optInt("coopVictories", 0),
            coopTilesGifted = o.optInt("coopTilesGifted", 0),
            kothWins = o.optInt("kothWins", 0),
            shiftyMatchesPlayed = o.optInt("shiftyMatchesPlayed", 0),
            growingMatchesPlayed = o.optInt("growingMatchesPlayed", 0),
            ffaMatchesPlayed = o.optInt("ffaMatchesPlayed", 0),
            wordLookupsUsed = o.optInt("wordLookupsUsed", 0),
            puzzlesExported = o.optInt("puzzlesExported", 0),
            themeCustomizedCount = o.optInt("themeCustomizedCount", 0),
            dailyAnyCompleted = o.optInt("dailyAnyCompleted", 0),
            gridlockCompleted = o.optInt("gridlockCompleted", 0),
            gridlockThreeStars = o.optInt("gridlockThreeStars", 0),
            bridgeConnectedCount = o.optInt("bridgeConnectedCount", 0),
            boardClearPerfectCount = o.optInt("boardClearPerfectCount", 0),
            clearBagClearedCount = o.optInt("clearBagClearedCount", 0),
            bestSpeedBlitzScore = o.optInt("bestSpeedBlitzScore", 0),
            dailyPuzzleThreeStars = o.optInt("dailyPuzzleThreeStars", 0)
        )
        val appliedUpdates = buildList {
            val arr = o.optJSONArray("appliedUpdates") ?: JSONArray()
            for (i in 0 until arr.length()) arr.optString(i, "").takeIf { it.isNotBlank() }?.let { add(it) }
        }
        return StoredAchievementsRecord(
            stats = stats,
            unlockedAtById = unlocks,
            processedMatchIds = processed,
            appliedUpdateKeys = appliedUpdates,
            hintedMatchIds = decodeHintedMatchIds(o)
        )
    }

    /**
     * Exports a single-file versioned JSON backup containing player profile, custom rulesets,
     * word overrides, match history, daily challenge records, achievements, Quick Play defaults,
     * network & display settings.
     *
     * Pass [includeDeviceSecrets] = false for any cloud-synced snapshot (e.g. Play Games Cloud)
     * so device-only Ed25519 signing keys and TURN credentials never leave the device.
     *
     * When [keyPassphrase] is non-empty, the private key is stored sealed with that passphrase
     * ([BackupKeyCipher]) instead of in plain hex. Restore then asks for the passphrase.
     */
    fun exportBackupJson(includeDeviceSecrets: Boolean = true, keyPassphrase: CharArray? = null): String {
        val accessibilityFile = File(rootDir, "accessibility_settings.json")
        val bundle = JSONObject().apply {
            put("format", "competitive-words-backup")
            put("version", 1)
            if (!includeDeviceSecrets) {
                put("deviceSecretsOmitted", true)
            }
            put("exportedAtEpochMs", System.currentTimeMillis())
            if (profileFile.exists() || includeDeviceSecrets) {
                // With no profile file and unreadable secrets, loadOrCreateProfile would hand back a
                // new, unsaved identity: exporting that key would report success with the wrong key.
                if (includeDeviceSecrets && !profileFile.exists() && loadSecretsResult() is SecretsLoadResult.Failed) {
                    throw IllegalStateException("Couldn't read the profile's identity key")
                }
                val p = try { loadOrCreateProfile() } catch (_: Throwable) { null }
                // A backup that promises the identity key must contain it; fail rather than report success.
                if (p == null && includeDeviceSecrets) {
                    throw IllegalStateException("Couldn't read the profile's identity key")
                }
                if (p != null) {
                    if (!includeDeviceSecrets) put("playerId", p.publicKeyHex)
                    // Sealing runs outside any catch: if encryption fails the export must fail,
                    // never silently drop (or worse, fall back to a plaintext) identity key.
                    val sealedKey = if (includeDeviceSecrets && keyPassphrase != null && keyPassphrase.isNotEmpty()) {
                        BackupKeyCipher.seal(p.privateKeyHex, p.publicKeyHex, keyPassphrase)
                    } else null
                    put("profile", JSONObject().apply {
                        put("displayName", p.displayName)
                        put("avatarColorHex", p.avatarColorHex)
                        if (includeDeviceSecrets) {
                            put("publicKeyHex", p.publicKeyHex)
                            if (sealedKey != null) {
                                put("encryptedPrivateKey", sealedKey)
                            } else {
                                put("privateKeyHex", p.privateKeyHex)
                            }
                        }
                    })
                }
            }
            if (rulesetsFile.exists()) try { put("rulesets", JSONArray(rulesetsFile.readText())) } catch (_: Throwable) {}
            if (overridesFile.exists()) try { put("overrides", JSONArray(overridesFile.readText())) } catch (_: Throwable) {}
            if (historyFile.exists()) try { put("history", JSONArray(historyFile.readText())) } catch (_: Throwable) {}
            if (dailyProgressFile.exists()) try { put("dailyProgress", JSONObject(dailyProgressFile.readText())) } catch (_: Throwable) {}
            if (achievementsFile.exists()) try { put("achievements", JSONObject(achievementsFile.readText())) } catch (_: Throwable) {}
            if (networkFile.exists()) try {
                val net = loadNetworkSettings()
                put("network", JSONObject().apply {
                    put("signalingUrl", net.signalingServerUrl)
                    put("stuns", JSONArray(net.stunUrls))
                    put("turnUrl", net.turnUrl)
                    put("turnUser", net.turnUsername)
                    if (includeDeviceSecrets) {
                        put("turnCred", net.turnCredential)
                    }
                    put("autoImportMessageTurns", net.autoImportMessageTurns)
                    put("useWebRedirectLinks", net.useWebRedirectLinks)
                    put("serveWasmWebApp", net.serveWasmWebApp)
                })
            } catch (_: Throwable) {}
            if (accessibilityFile.exists()) try { put("accessibility", JSONObject(accessibilityFile.readText())) } catch (_: Throwable) {}
            if (quickPlayFile.exists()) try { put("quickPlay", JSONObject(quickPlayFile.readText())) } catch (_: Throwable) {}
            if (wordBankFile.exists()) try { put("wordBank", JSONArray(wordBankFile.readText())) } catch (_: Throwable) {}
            if (duplicateStatsFile.exists()) try { put("duplicateStats", JSONObject(duplicateStatsFile.readText())) } catch (_: Throwable) {}
            if (pinnedRulesetsFile.exists()) try { put("pinnedRulesets", JSONArray(pinnedRulesetsFile.readText())) } catch (_: Throwable) {}
            if (growingBoardStatsFile.exists()) try { put("growingBoardStats", JSONObject(growingBoardStatsFile.readText())) } catch (_: Throwable) {}
            if (itemModeProgressFile.exists()) try { put("itemModeProgress", JSONObject(itemModeProgressFile.readText())) } catch (_: Throwable) {}
            if (customThemesFile.exists()) try { put("customThemes", JSONArray(customThemesFile.readText())) } catch (_: Throwable) {}
        }
        return bundle.toString()
    }

    /** A backup file's text, and how many matches had to be saved without their replay to fit the size limit. */
    data class SizedBackup(val json: String, val matchesWithoutReplay: Int)

    /**
     * [exportBackupJson] kept within [maxBytes], the most a restore accepts. When it is too big, the oldest
     * matches keep their result but lose the board and turns; favourites lose theirs last.
     */
    fun exportBackupWithin(maxBytes: Int, keyPassphrase: CharArray? = null): SizedBackup {
        val full = exportBackupJson(keyPassphrase = keyPassphrase)
        var excess = full.toByteArray(Charsets.UTF_8).size - maxBytes
        if (excess <= 0) return SizedBackup(full, 0)
        val bundle = JSONObject(full)
        val history = bundle.optJSONArray("history") ?: return SizedBackup(full, 0)
        val oldestFirst = history.length() - 1 downTo 0
        val (favourites, others) = oldestFirst.partition { history.getJSONObject(it).optBoolean("isFavorite", false) }
        var trimmed = 0
        for (index in others + favourites) {
            if (excess <= 0) break
            val entry = history.getJSONObject(index)
            val before = entry.toString().toByteArray(Charsets.UTF_8).size
            val resigned = decodeResignedSeats(entry)
            REPLAY_DETAIL_KEYS.forEach { entry.remove(it) }
            if (resigned.isNotEmpty()) entry.put("resigned", JSONArray(resigned.toList()))
            val saved = before - entry.toString().toByteArray(Charsets.UTF_8).size
            if (saved <= 0) continue
            excess -= saved
            trimmed++
        }
        return SizedBackup(bundle.toString(), trimmed)
    }

    /** A large backup leaves out the oldest replays; keep the ones this phone still has. */
    private fun keepLocalReplays(restored: JSONArray) {
        val local = runCatching { JSONArray(historyFile.readText()) }.getOrNull() ?: return
        val localById = (0 until local.length()).mapNotNull { local.optJSONObject(it) }.associateBy { it.optString("matchId") }
        for (i in 0 until restored.length()) {
            val entry = restored.optJSONObject(i) ?: continue
            if (entry.has("playRecords")) continue
            val mine = localById[entry.optString("matchId")] ?: continue
            REPLAY_DETAIL_KEYS.forEach { key -> if (mine.has(key)) entry.put(key, mine.get(key)) }
        }
    }

    /**
     * Validates and atomically restores a single-file JSON backup exported by [exportBackupJson].
     *
     * A backup whose private key is passphrase-protected fails with [BackupPassphraseRequiredException]
     * when [keyPassphrase] is missing, and with [BackupKeyCipher.WrongPassphraseException] when it is wrong.
     * Nothing is restored in either case.
     */
    fun importBackupJson(rawJson: String, keyPassphrase: CharArray? = null): Result<Int> = runCatching {
        require(rawJson.length <= MAX_IMPORT_BACKUP_CHARS) {
            "Backup file exceeds maximum allowed size"
        }
        val o = JSONObject(rawJson)
        require(o.optString("format") == "competitive-words-backup") {
            "Not a Competitive Words backup file"
        }
        val secretsOmitted = o.optBoolean("deviceSecretsOmitted", false)
        var sections = 0
        // Every section is validated before anything is written: files are staged here and the
        // profile and network settings are saved only after all of them are in place.
        val stagedFiles = LinkedHashMap<File, String>()
        val afterFiles = mutableListOf<() -> Unit>()
        // Files the profile and network writes in [afterFiles] change; only these are rolled back.
        val afterFileTargets = LinkedHashSet<File>()
        fun stage(target: File, content: String) { stagedFiles[target] = content }
        o.optJSONObject("profile")?.let { prof ->
            require(prof.has("displayName")) { "Invalid profile section" }
            val safeName = Ruleset.sanitizeName(prof.getString("displayName")).take(32).ifBlank { "Player" }
            val importedPub = prof.optString("publicKeyHex", "").trim()
            val sealedPriv = prof.optString("encryptedPrivateKey", "").trim()
            val importedPriv = if (sealedPriv.isNotEmpty()) {
                if (keyPassphrase == null || keyPassphrase.isEmpty()) throw BackupPassphraseRequiredException()
                BackupKeyCipher.open(sealedPriv, importedPub, keyPassphrase).trim()
            } else {
                prof.optString("privateKeyHex", "").trim()
            }
            if (importedPriv.isNotEmpty() || importedPub.isNotEmpty()) {
                val seed = hexToBytesOrNull(importedPriv)
                val pubBytes = hexToBytesOrNull(importedPub)
                require(seed != null && seed.size == 32 && pubBytes != null && pubBytes.size == 32) {
                    "Invalid Ed25519 keypair in backup profile"
                }
                val derivedPub = try {
                    Ed25519.derivePublicKey(seed).toHex()
                } finally {
                    seed.fill(0)
                }
                require(derivedPub.equals(importedPub, ignoreCase = true)) {
                    "Mismatched Ed25519 public/private keypair in backup profile"
                }
                val restoredProfile = PlayerProfile(
                    displayName = safeName,
                    avatarColorHex = prof.optLong("avatarColorHex", 0xFF1A73E8L),
                    publicKeyHex = derivedPub,
                    privateKeyHex = importedPriv.lowercase()
                )
                afterFiles += { saveProfile(restoredProfile) }
                afterFileTargets += listOf(secretsFile, profileFile)
            } else {
                require(secretsOmitted) { "Invalid profile section" }
                // Secret-free cloud snapshot: preserve this device's Ed25519 keypair
                val avatarColor = if (prof.has("avatarColorHex")) prof.optLong("avatarColorHex") else null
                afterFileTargets += listOf(secretsFile, profileFile)
                afterFiles += {
                    val existing = loadOrCreateProfile()
                    saveProfile(
                        existing.copy(
                            displayName = safeName,
                            avatarColorHex = avatarColor ?: existing.avatarColorHex
                        )
                    )
                }
            }
            sections++
        }
        o.optJSONArray("rulesets")?.let { arr ->
            require(arr.length() <= 200) { "Backup contains too many rulesets" }
            stage(rulesetsFile, arr.toString(2))
            sections++
        }
        o.optJSONArray("overrides")?.let { arr ->
            require(arr.length() <= 200) { "Backup contains too many override lists" }
            stage(overridesFile, arr.toString(2))
            sections++
        }
        o.optJSONArray("history")?.let { arr ->
            if (o.optBoolean("deviceSecretsOmitted", false)) {
                // The backup came from another phone's identity, and this phone keeps its own.
                claimRestoredHistory(
                    (0 until arr.length()).mapNotNull { arr.optJSONObject(it) },
                    o.optString("playerId", ""),
                    loadOrCreateProfile().publicKeyHex
                )
            }
            keepLocalReplays(arr)
            stage(historyFile, arr.toString())
            sections++
        }
        o.optJSONObject("dailyProgress")?.let { dp ->
            stage(dailyProgressFile, dp.toString(2))
            sections++
        }
        o.optJSONObject("achievements")?.let { ach ->
            stage(achievementsFile, ach.toString(2))
            sections++
        }
        o.optJSONObject("network")?.let { net ->
            val rawSignalingUrl = net.optString("signalingUrl", NetworkSettings().signalingServerUrl).trim()
            require(!NetworkSettings.isInsecureRemoteRelayUrl(rawSignalingUrl)) {
                "Backup network settings contain an insecure plaintext signaling URL"
            }
            val stuns = net.optJSONArray("stuns")?.let { a ->
                (0 until minOf(a.length(), 16))
                    .map { a.getString(it).trim() }
                    .filter { it.lowercase().startsWith("stun:") && !it.contains('@') && !it.contains('/') && it.length <= 256 }
            }?.ifEmpty { NetworkSettings().stunUrls } ?: NetworkSettings().stunUrls
            val existingCred = if (net.has("turnCred")) net.optString("turnCred", "") else loadNetworkSettings().turnCredential
            val restoredNetwork = NetworkSettings(
                signalingServerUrl = rawSignalingUrl,
                stunUrls = stuns,
                turnUrl = net.optString("turnUrl", "").trim().take(256),
                turnUsername = net.optString("turnUser", "").trim().take(128),
                turnCredential = existingCred.take(256),
                autoImportMessageTurns = net.optBoolean("autoImportMessageTurns", false),
                useWebRedirectLinks = net.optBoolean("useWebRedirectLinks", false),
                serveWasmWebApp = net.optBoolean("serveWasmWebApp", false)
            )
            afterFiles += { saveNetworkSettings(restoredNetwork) }
            afterFileTargets += listOf(secretsFile, networkFile)
            sections++
        }
        o.optJSONObject("accessibility")?.let { acc ->
            stage(File(rootDir, "accessibility_settings.json"), acc.toString(2))
            sections++
        }
        o.optJSONObject("quickPlay")?.let { qp ->
            stage(quickPlayFile, qp.toString(2))
            sections++
        }
        o.optJSONArray("wordBank")?.let { wb ->
            stage(wordBankFile, wb.toString(2))
            sections++
        }
        o.optJSONObject("duplicateStats")?.let { ds ->
            stage(duplicateStatsFile, ds.toString(2))
            sections++
        }
        o.optJSONArray("pinnedRulesets")?.let { pr ->
            stage(pinnedRulesetsFile, pr.toString(2))
            sections++
        }
        o.optJSONObject("growingBoardStats")?.let { gb ->
            stage(growingBoardStatsFile, gb.toString(2))
            sections++
        }
        o.optJSONObject("itemModeProgress")?.let { imp ->
            stage(itemModeProgressFile, imp.toString(2))
            sections++
        }
        o.optJSONArray("customThemes")?.let { ct ->
            val decoded = decodeCustomThemeDictionaries(ct)
            stage(customThemesFile, encodeCustomThemeDictionaries(decoded).toString(2))
            sections++
        }
        require(sections > 0) { "Backup file contained no restorable sections" }
        if (afterFiles.isNotEmpty()) {
            // Profile and network writes go through the encrypted secrets; check they can be updated
            // before any file is replaced.
            val secretsRes = loadSecretsResult()
            if (secretsRes is SecretsLoadResult.Failed) {
                throw IllegalStateException("Refusing to restore over unreadable encrypted secrets: ${secretsRes.reason}", secretsRes.cause)
            }
        }
        // Everything the restore writes is snapshotted first. If a later step fails (a profile or
        // network write after the files were moved in), it is all put back, so a restore reported as
        // failed leaves nothing half-applied. Files the restore doesn't write are left alone.
        synchronized(settingsWriteLock) {
            val touched = (stagedFiles.keys + afterFileTargets).distinct()
            val originals = touched.associateWith { f -> if (f.isFile) f.readBytes() else null }
            try {
                commitStagedRestore(stagedFiles)
                afterFiles.forEach { it() }
            } catch (e: Throwable) {
                for ((file, bytes) in originals) {
                    // A staged file someone else rewrote since the restore moved it in keeps their write.
                    val stagedText = stagedFiles[file]
                    if (stagedText != null && file.isFile &&
                        runCatching { file.readText() }.getOrNull() != stagedText
                    ) {
                        continue
                    }
                    val _ = runCatching {
                        if (bytes == null) {
                            file.delete()
                        } else {
                            file.parentFile?.mkdirs()
                            val tmp = File(file.parentFile, "${file.name}.rollback")
                            tmp.writeBytes(bytes)
                            if (!tmp.renameTo(file)) {
                                file.writeBytes(bytes)
                                tmp.delete()
                            }
                        }
                    }
                }
                throw e
            }
        }
        sections
    }

    /**
     * Writes every staged file to a temporary copy first, so a write failure leaves all originals
     * untouched; only then are the copies moved over the originals.
     */
    private fun commitStagedRestore(staged: Map<File, String>) {
        val temps = LinkedHashMap<File, File>()
        try {
            for ((target, content) in staged) {
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, "${target.name}.restore")
                tmp.writeText(content)
                temps[target] = tmp
            }
        } catch (e: Exception) {
            temps.values.forEach { try { it.delete() } catch (_: Throwable) {} }
            throw e
        }
        for ((target, tmp) in temps) {
            if (!tmp.renameTo(target)) {
                target.writeText(tmp.readText())
                try { tmp.delete() } catch (_: Throwable) {}
            }
        }
    }

    /**
     * Produces a compact JSON backup tailored for Firestore cloud sync (< 300 KB).
     * Includes custom rulesets, overrides, achievements, daily progress, word bank,
     * duplicate stats, Quick Play defaults, accessibility settings, and compact match
     * history records (enough to fully recompute Stats, Analytics, and AI Ladder).
     */
    fun exportCompactCloudBackupJson(localPlayerId: String, maxHistoryEntries: Int = 80): String {
        val accessibilityFile = File(rootDir, "accessibility_settings.json")
        val bundle = JSONObject().apply {
            put("format", "competitive-words-backup")
            put("version", 1)
            put("exportedAtEpochMs", System.currentTimeMillis())
            // Which player in the history is the account owner: another phone has its own player id.
            put("playerId", localPlayerId)
            if (rulesetsFile.exists()) try { put("rulesets", JSONArray(rulesetsFile.readText())) } catch (_: Throwable) {}
            if (overridesFile.exists()) try { put("overrides", JSONArray(overridesFile.readText())) } catch (_: Throwable) {}
            if (dailyProgressFile.exists()) try { put("dailyProgress", JSONObject(dailyProgressFile.readText())) } catch (_: Throwable) {}
            if (achievementsFile.exists()) try { put("achievements", JSONObject(achievementsFile.readText())) } catch (_: Throwable) {}
            if (accessibilityFile.exists()) try { put("accessibility", JSONObject(accessibilityFile.readText())) } catch (_: Throwable) {}
            if (quickPlayFile.exists()) try { put("quickPlay", JSONObject(quickPlayFile.readText())) } catch (_: Throwable) {}
            if (wordBankFile.exists()) try { put("wordBank", JSONArray(wordBankFile.readText())) } catch (_: Throwable) {}
            if (duplicateStatsFile.exists()) try { put("duplicateStats", JSONObject(duplicateStatsFile.readText())) } catch (_: Throwable) {}
            if (pinnedRulesetsFile.exists()) try { put("pinnedRulesets", JSONArray(pinnedRulesetsFile.readText())) } catch (_: Throwable) {}
            if (growingBoardStatsFile.exists()) try { put("growingBoardStats", JSONObject(growingBoardStatsFile.readText())) } catch (_: Throwable) {}
            if (itemModeProgressFile.exists()) try { put("itemModeProgress", JSONObject(itemModeProgressFile.readText())) } catch (_: Throwable) {}
            if (customThemesFile.exists()) {
                try {
                    val dicts = loadCustomThemeDictionaries()
                    if (dicts.isNotEmpty()) {
                        val compactArr = JSONArray()
                        var approxChars = 0
                        for (d in dicts) {
                            val obj = JSONObject().apply {
                                put("id", d.id)
                                put("name", d.name)
                                put("updatedAtEpochMs", d.updatedAtEpochMs)
                                put("words", JSONArray().apply { d.words.forEach { put(it) } })
                            }
                            val s = obj.toString()
                            if (approxChars + s.length > 60_000) break
                            compactArr.put(obj)
                            approxChars += s.length
                        }
                        if (compactArr.length() > 0) put("customThemes", compactArr)
                    }
                } catch (_: Throwable) {}
            }
            if (historyFile.exists()) {
                try {
                    val raw = JSONArray(historyFile.readText())
                    val compactHistory = JSONArray()
                    val count = minOf(raw.length(), maxHistoryEntries)
                    for (i in 0 until count) {
                        val src = raw.getJSONObject(i)
                        compactHistory.put(JSONObject().apply {
                            put("matchId", src.getString("matchId"))
                            put("rulesetName", src.optString("rulesetName", ""))
                            put("boardSize", src.optString("boardSize", "15×15"))
                            put("topology", src.optString("topology", "Flat"))
                            put("completed", src.optLong("completed", 0L))
                            src.optJSONObject("names")?.let { put("names", it) }
                            src.optJSONObject("pids")?.let { put("pids", it) }
                            src.optJSONObject("scores")?.let { put("scores", it) }
                            put("bestWord", src.optString("bestWord", "—"))
                            put("bestWordScore", src.optInt("bestWordScore", 0))
                            put("turns", src.optInt("turns", 0))
                            put("reason", src.optString("reason", ""))
                            decodeResignedSeats(src).takeIf { it.isNotEmpty() }?.let { put("resigned", JSONArray(it.toList())) }
                            put("rackSize", src.optInt("rackSize", 7))
                            put("fullRackBonus", src.optInt("fullRackBonus", 50))
                            if (src.optBoolean("isReplay", false)) put("isReplay", true)
                            if (src.optBoolean("usedHints", false)) put("usedHints", true)
                            if (src.has("ownerUsedHints")) put("ownerUsedHints", src.optBoolean("ownerUsedHints"))
                            if (src.optBoolean("eloFrozen", false)) put("eloFrozen", true)
                            if (src.optBoolean("cheatProof", false)) put("cheatProof", true)
                            decodeTeamWon(src)?.let { put("teamWon", it) }
                        })
                    }
                    put("history", compactHistory)
                } catch (_: Throwable) {}
            }
        }
        return bundle.toString()
    }

    /**
     * Merges a cloud backup JSON into local storage without discarding local-only progress:
     * - Unions custom rulesets by id
     * - Unions match history by matchId (preferring local fuller entries with boards/replays)
     * - Merges daily progress, achievements, duplicate stats, and word bank non-destructively
     * - Optionally applies Quick Play & accessibility settings when restoring or when local is fresh
     */
    fun mergeCloudBackupJson(
        rawJson: String,
        localPlayerId: String,
        overwriteSettings: Boolean = false
    ): Result<Int> = runCatching {
        require(rawJson.length <= MAX_IMPORT_BACKUP_CHARS) {
            "Cloud backup exceeds maximum allowed size"
        }
        val o = JSONObject(rawJson)
        require(o.optString("format") == "competitive-words-backup") {
            "Not a Competitive Words cloud backup"
        }
        var mergedSections = 0

        // 1. Custom Rulesets (union by id)
        o.optJSONArray("rulesets")?.let { cloudArr ->
            val existing = if (rulesetsFile.exists()) runCatching { JSONArray(rulesetsFile.readText()) }.getOrNull() else null
            val byId = LinkedHashMap<String, JSONObject>()
            if (existing != null) {
                for (i in 0 until existing.length()) {
                    val obj = existing.getJSONObject(i)
                    byId[obj.optString("id", "local_$i")] = obj
                }
            }
            val cap = minOf(cloudArr.length(), 200)
            for (i in 0 until cap) {
                val obj = cloudArr.getJSONObject(i)
                val id = obj.optString("id", "cloud_$i")
                if (id !in byId) {
                    byId[id] = obj
                }
            }
            val merged = JSONArray().apply { byId.values.forEach { put(it) } }
            writeAtomic(rulesetsFile, merged.toString(2))
            mergedSections++
        }

        // 2. Match History (union by matchId; keep local full entry if present)
        o.optJSONArray("history")?.let { cloudArr ->
            val existing = if (historyFile.exists()) runCatching { JSONArray(historyFile.readText()) }.getOrNull() else null
            val byId = LinkedHashMap<String, JSONObject>()
            if (existing != null) {
                for (i in 0 until existing.length()) {
                    val obj = existing.getJSONObject(i)
                    byId[obj.optString("matchId", "local_$i")] = obj
                }
            }
            val cap = minOf(cloudArr.length(), 1000)
            for (i in 0 until cap) {
                val obj = cloudArr.getJSONObject(i)
                val id = obj.optString("matchId", "")
                if (id.isNotBlank() && id !in byId) byId[id] = obj
            }
            claimRestoredHistory(byId.values, o.optString("playerId", ""), localPlayerId)
            val sorted = byId.values.sortedByDescending { it.optLong("completed", 0L) }
            val merged = JSONArray().apply { sorted.forEach { put(it) } }
            writeAtomic(historyFile, merged.toString(2))
            mergedSections++
        }

        // 3. Daily Progress (union completedDates, max scores)
        o.optJSONObject("dailyProgress")?.let { dp ->
            val localDp = loadDailyProgress()
            val cloudDates = buildSet {
                val arr = dp.optJSONArray("completedDates") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val d = arr.optString(i, "")
                    if (d.isNotBlank()) add(d)
                }
            }
            val mergedDates = localDp.completedDates + cloudDates
            val cloudLast = dp.optString("lastCompletedDate", "").ifBlank { null }
            val latestDate = listOfNotNull(localDp.lastCompletedDate, cloudLast, mergedDates.maxOrNull()).maxOrNull()
            fun mergeMaxIntMap(local: Map<String, Int>, obj: JSONObject?, maxCap: Int = Int.MAX_VALUE): Map<String, Int> {
                val out = LinkedHashMap(local)
                obj?.keys()?.forEach { k ->
                    val v = obj.optInt(k, 0).coerceIn(0, maxCap)
                    out[k] = maxOf(out[k] ?: 0, v)
                }
                return out
            }
            // A date counts for achievements if either copy has it finished without hints.
            val hintFreeDates = (localDp.completedDates - localDp.hintedDates) + (cloudDates - decodeDates(dp, "hintedDates"))
            // Likewise, a puzzle keeps its first-try stars if either copy has them.
            val cloudRetried = decodeDates(dp, "puzzleRetried")
            val firstTryPuzzles = localDp.puzzleStarsByDate.filter { it.value >= 3 }.keys - localDp.puzzleRetriedDates +
                mergeMaxIntMap(emptyMap(), dp.optJSONObject("puzzleStars"), 3).filter { it.value >= 3 }.keys.minus(cloudRetried)
            val mergedDp = DailyChallengeProgress(
                lastCompletedDate = latestDate,
                completedDates = mergedDates,
                bestDailyScore = maxOf(localDp.bestDailyScore, dp.optInt("bestDailyScore", 0)),
                solitaireBestScore = maxOf(localDp.solitaireBestScore, dp.optInt("solitaireBestScore", 0)),
                puzzleStarsByDate = mergeMaxIntMap(localDp.puzzleStarsByDate, dp.optJSONObject("puzzleStars"), 3),
                puzzleBestScoreByDate = mergeMaxIntMap(localDp.puzzleBestScoreByDate, dp.optJSONObject("puzzleScores")),
                blitzBestScore = maxOf(localDp.blitzBestScore, dp.optInt("blitzBestScore", 0)),
                gridlockStarsByDate = mergeMaxIntMap(localDp.gridlockStarsByDate, dp.optJSONObject("gridlockStars"), 3),
                gridlockBestScoreByDate = mergeMaxIntMap(localDp.gridlockBestScoreByDate, dp.optJSONObject("gridlockScores")),
                gridlockBestWordsByDate = mergeMaxIntMap(localDp.gridlockBestWordsByDate, dp.optJSONObject("gridlockWords")),
                bridgeStarsByDate = mergeMaxIntMap(localDp.bridgeStarsByDate, dp.optJSONObject("bridgeStars"), 3),
                bridgeBestScoreByDate = mergeMaxIntMap(localDp.bridgeBestScoreByDate, dp.optJSONObject("bridgeScores")),
                boardClearStarsByDate = mergeMaxIntMap(localDp.boardClearStarsByDate, dp.optJSONObject("boardClearStars"), 3),
                boardClearBestScoreByDate = mergeMaxIntMap(localDp.boardClearBestScoreByDate, dp.optJSONObject("boardClearScores")),
                clearBagBestTurns = listOf(localDp.clearBagBestTurns, dp.optInt("clearBagBestTurns", 0)).filter { it > 0 }.minOrNull() ?: 0,
                clearBagBestScore = maxOf(localDp.clearBagBestScore, dp.optInt("clearBagBestScore", 0)),
                hintedDates = mergedDates - hintFreeDates,
                solitaireBestHintFreeScore = maxOf(localDp.solitaireBestHintFreeScore, decodeSolitaireBestHintFree(dp)),
                puzzleRetriedDates = localDp.puzzleRetriedDates + cloudRetried - firstTryPuzzles
            )
            saveDailyProgress(mergedDp)
            mergedSections++
        }

        // 4. Achievements (take max counters & union unlocked badge timestamps)
        o.optJSONObject("achievements")?.let { ach ->
            val cloudRec = decodeAchievementsRecord(ach)
            val localRec = loadOrBackfillAchievementRecord(localPlayerId)
            val ls = localRec.stats
            val cs = cloudRec.stats
            val mergedStats = AchievementStatsSnapshot(
                matchesPlayed = maxOf(ls.matchesPlayed, cs.matchesPlayed),
                matchesWon = maxOf(ls.matchesWon, cs.matchesWon),
                totalWordsPlayed = maxOf(ls.totalWordsPlayed, cs.totalWordsPlayed),
                totalPointsScored = maxOf(ls.totalPointsScored, cs.totalPointsScored),
                maxSingleWordScore = maxOf(ls.maxSingleWordScore, cs.maxSingleWordScore),
                fullRackBingos = maxOf(ls.fullRackBingos, cs.fullRackBingos),
                maxAiTierBeaten = maxOf(ls.maxAiTierBeaten, cs.maxAiTierBeaten),
                dailyChallengesCompleted = maxOf(ls.dailyChallengesCompleted, cs.dailyChallengesCompleted),
                bestSolitaireScore = maxOf(ls.bestSolitaireScore, cs.bestSolitaireScore),
                wrappedBoardMatches = maxOf(ls.wrappedBoardMatches, cs.wrappedBoardMatches),
                customRulesetsCreated = maxOf(ls.customRulesetsCreated, cs.customRulesetsCreated),
                languagesPlayed = ls.languagesPlayed + cs.languagesPlayed,
                reverseWordsPlayed = maxOf(ls.reverseWordsPlayed, cs.reverseWordsPlayed),
                bidirectionalDoubleWordsPlayed = maxOf(ls.bidirectionalDoubleWordsPlayed, cs.bidirectionalDoubleWordsPlayed),
                palindromeTripleWordsPlayed = maxOf(ls.palindromeTripleWordsPlayed, cs.palindromeTripleWordsPlayed),
                bestHintFreeWinStreak = maxOf(ls.bestHintFreeWinStreak, cs.bestHintFreeWinStreak),
                longestWordLength = maxOf(ls.longestWordLength, cs.longestWordLength),
                maxWordsInSinglePlay = maxOf(ls.maxWordsInSinglePlay, cs.maxWordsInSinglePlay),
                palindromesPlayed = maxOf(ls.palindromesPlayed, cs.palindromesPlayed),
                grid2x2Count = maxOf(ls.grid2x2Count, cs.grid2x2Count),
                grid3x3Count = maxOf(ls.grid3x3Count, cs.grid3x3Count),
                doubleLetterWordsPlayed = maxOf(ls.doubleLetterWordsPlayed, cs.doubleLetterWordsPlayed),
                highValueTileWordsPlayed = maxOf(ls.highValueTileWordsPlayed, cs.highValueTileWordsPlayed),
                edgeTilesPlayed = maxOf(ls.edgeTilesPlayed, cs.edgeTilesPlayed),
                cornerTilesPlayed = maxOf(ls.cornerTilesPlayed, cs.cornerTilesPlayed),
                itemDropsClaimed = maxOf(ls.itemDropsClaimed, cs.itemDropsClaimed),
                stackedTilesPlayed = maxOf(ls.stackedTilesPlayed, cs.stackedTilesPlayed),
                playedTargetWords = ls.playedTargetWords + cs.playedTargetWords,
                specialModesPlayed = ls.specialModesPlayed + cs.specialModesPlayed,
                territoryWins = maxOf(ls.territoryWins, cs.territoryWins),
                bestTerritoryCluster = maxOf(ls.bestTerritoryCluster, cs.bestTerritoryCluster),
                draftWins = maxOf(ls.draftWins, cs.draftWins),
                bombsDefusedTotal = maxOf(ls.bombsDefusedTotal, cs.bombsDefusedTotal),
                bombWins = maxOf(ls.bombWins, cs.bombWins),
                coopVictories = maxOf(ls.coopVictories, cs.coopVictories),
                coopTilesGifted = maxOf(ls.coopTilesGifted, cs.coopTilesGifted),
                kothWins = maxOf(ls.kothWins, cs.kothWins),
                shiftyMatchesPlayed = maxOf(ls.shiftyMatchesPlayed, cs.shiftyMatchesPlayed),
                growingMatchesPlayed = maxOf(ls.growingMatchesPlayed, cs.growingMatchesPlayed),
                ffaMatchesPlayed = maxOf(ls.ffaMatchesPlayed, cs.ffaMatchesPlayed),
                wordLookupsUsed = maxOf(ls.wordLookupsUsed, cs.wordLookupsUsed),
                puzzlesExported = maxOf(ls.puzzlesExported, cs.puzzlesExported),
                themeCustomizedCount = maxOf(ls.themeCustomizedCount, cs.themeCustomizedCount),
                dailyAnyCompleted = maxOf(ls.dailyAnyCompleted, cs.dailyAnyCompleted),
                gridlockCompleted = maxOf(ls.gridlockCompleted, cs.gridlockCompleted),
                gridlockThreeStars = maxOf(ls.gridlockThreeStars, cs.gridlockThreeStars),
                bridgeConnectedCount = maxOf(ls.bridgeConnectedCount, cs.bridgeConnectedCount),
                boardClearPerfectCount = maxOf(ls.boardClearPerfectCount, cs.boardClearPerfectCount),
                clearBagClearedCount = maxOf(ls.clearBagClearedCount, cs.clearBagClearedCount),
                bestSpeedBlitzScore = maxOf(ls.bestSpeedBlitzScore, cs.bestSpeedBlitzScore),
                dailyPuzzleThreeStars = maxOf(ls.dailyPuzzleThreeStars, cs.dailyPuzzleThreeStars)
            )
            val mergedUnlocks = LinkedHashMap(localRec.unlockedAtById)
            cloudRec.unlockedAtById.forEach { (id, ts) -> mergedUnlocks.putIfAbsent(id, ts) }
            val eval = AchievementEngine.evaluate(mergedStats, mergedUnlocks)
            saveAchievementsRecord(
                StoredAchievementsRecord(
                    stats = mergedStats,
                    unlockedAtById = eval.updatedUnlockMap,
                    processedMatchIds = localRec.processedMatchIds + cloudRec.processedMatchIds,
                    appliedUpdateKeys = (cloudRec.appliedUpdateKeys + localRec.appliedUpdateKeys).distinct(),
                    hintedMatchIds = cloudRec.hintedMatchIds + localRec.hintedMatchIds
                )
            )
            mergedSections++
        }

        // 5. Word Bank (union by normalized word)
        o.optJSONArray("wordBank")?.let { wb ->
            val existing = if (wordBankFile.exists()) runCatching { JSONArray(wordBankFile.readText()) }.getOrNull() else null
            val byWord = LinkedHashMap<String, JSONObject>()
            if (existing != null) {
                for (i in 0 until existing.length()) {
                    val obj = existing.getJSONObject(i)
                    byWord[obj.optString("word", "").uppercase()] = obj
                }
            }
            for (i in 0 until wb.length()) {
                val obj = wb.getJSONObject(i)
                val key = obj.optString("word", "").uppercase()
                if (key.isNotBlank() && key !in byWord) byWord[key] = obj
            }
            writeAtomic(wordBankFile, JSONArray().apply { byWord.values.forEach { put(it) } }.toString(2))
            mergedSections++
        }

        // 5b. Pinned Rulesets (union)
        o.optJSONArray("pinnedRulesets")?.let { pr ->
            val cloudPinned = buildSet {
                for (i in 0 until pr.length()) {
                    val id = pr.optString(i, "").trim()
                    if (id.isNotEmpty()) add(id)
                }
            }
            if (cloudPinned.isNotEmpty()) {
                savePinnedRulesetIds(loadPinnedRulesetIds() + cloudPinned)
                mergedSections++
            }
        }

        // 5c. Duplicate Mode Stats (take max records)
        o.optJSONObject("duplicateStats")?.let { ds ->
            val local = loadDuplicateStats()
            val cloud = decodeDuplicateStats(ds)
            saveDuplicateStats(
                DuplicateMatchEngine.DuplicateStatsSummary(
                    matchesCompleted = maxOf(local.matchesCompleted, cloud.matchesCompleted),
                    bestEfficiencyPercent = maxOf(local.bestEfficiencyPercent, cloud.bestEfficiencyPercent),
                    bestHumanScore = maxOf(local.bestHumanScore, cloud.bestHumanScore),
                    totalRoundsPlayed = maxOf(local.totalRoundsPlayed, cloud.totalRoundsPlayed)
                )
            )
            mergedSections++
        }

        // 5d. Growing Board Stats (take max records)
        o.optJSONObject("growingBoardStats")?.let { gb ->
            val localGb = loadGrowingBoardStats()
            val cloudGb = decodeGrowingBoardStats(gb)
            val mergedGb = GrowingBoardStatsSummary(
                gamesPlayed = maxOf(localGb.gamesPlayed, cloudGb.gamesPlayed),
                bestBoardSize = maxOf(localGb.bestBoardSize, cloudGb.bestBoardSize),
                bestStageReached = maxOf(localGb.bestStageReached, cloudGb.bestStageReached),
                bestSoloScore = maxOf(localGb.bestSoloScore, cloudGb.bestSoloScore),
                bestCoopScore = maxOf(localGb.bestCoopScore, cloudGb.bestCoopScore),
                bestCompetitiveScore = maxOf(localGb.bestCompetitiveScore, cloudGb.bestCompetitiveScore),
                bestHardDecayBoardSize = maxOf(localGb.bestHardDecayBoardSize, cloudGb.bestHardDecayBoardSize)
            )
            saveGrowingBoardStats(mergedGb)
            mergedSections++
        }

        // 5e. Item Mode Unlock Progress (merge max stats, usage counts & union unlocked IDs)
        o.optJSONObject("itemModeProgress")?.let { imp ->
            val localImp = loadItemUnlockProgress()
            val cloudImp = decodeItemUnlockProgress(imp)
            val allUsageKeys = localImp.itemUsageCounts.keys + cloudImp.itemUsageCounts.keys
            val mergedUsage = allUsageKeys.associateWith { k ->
                maxOf(localImp.itemUsageCounts[k] ?: 0, cloudImp.itemUsageCounts[k] ?: 0)
            }.filterValues { it > 0 }
            val mergedImp = com.competitivewords.core.engine.ItemUnlockProgress(
                matchesPlayed = maxOf(localImp.matchesPlayed, cloudImp.matchesPlayed),
                matchesWon = maxOf(localImp.matchesWon, cloudImp.matchesWon),
                totalPointsScored = maxOf(localImp.totalPointsScored, cloudImp.totalPointsScored),
                totalWordsPlayed = maxOf(localImp.totalWordsPlayed, cloudImp.totalWordsPlayed),
                totalItemsUsed = maxOf(localImp.totalItemsUsed, cloudImp.totalItemsUsed),
                bestSingleWordScore = maxOf(localImp.bestSingleWordScore, cloudImp.bestSingleWordScore),
                longestWordLength = maxOf(localImp.longestWordLength, cloudImp.longestWordLength),
                itemDropsClaimed = maxOf(localImp.itemDropsClaimed, cloudImp.itemDropsClaimed),
                stackedTilesPlayed = maxOf(localImp.stackedTilesPlayed, cloudImp.stackedTilesPlayed),
                maxWordsInSinglePlay = maxOf(localImp.maxWordsInSinglePlay, cloudImp.maxWordsInSinglePlay),
                palindromesPlayed = maxOf(localImp.palindromesPlayed, cloudImp.palindromesPlayed),
                grid2x2Count = maxOf(localImp.grid2x2Count, cloudImp.grid2x2Count),
                grid3x3Count = maxOf(localImp.grid3x3Count, cloudImp.grid3x3Count),
                doubleLetterWordsPlayed = maxOf(localImp.doubleLetterWordsPlayed, cloudImp.doubleLetterWordsPlayed),
                highValueTileWordsPlayed = maxOf(localImp.highValueTileWordsPlayed, cloudImp.highValueTileWordsPlayed),
                blankTileWordsPlayed = maxOf(localImp.blankTileWordsPlayed, cloudImp.blankTileWordsPlayed),
                edgeTilesPlayed = maxOf(localImp.edgeTilesPlayed, cloudImp.edgeTilesPlayed),
                cornerTilesPlayed = maxOf(localImp.cornerTilesPlayed, cloudImp.cornerTilesPlayed),
                playedTargetWords = localImp.playedTargetWords + cloudImp.playedTargetWords,
                itemUsageCounts = mergedUsage,
                unlockedItemIds = localImp.unlockedItemIds + cloudImp.unlockedItemIds,
                unlockedAchievementIds = localImp.unlockedAchievementIds + cloudImp.unlockedAchievementIds,
                sandboxAllUnlocked = localImp.sandboxAllUnlocked || cloudImp.sandboxAllUnlocked
            )
            saveItemUnlockProgress(mergedImp)
            mergedSections++
        }

        // 5f. Custom Theme Dictionaries (union by id, preferring newer updatedAtEpochMs)
        o.optJSONArray("customThemes")?.let { ctArr ->
            val localList = loadCustomThemeDictionaries()
            val cloudList = decodeCustomThemeDictionaries(ctArr)
            if (cloudList.isNotEmpty()) {
                val byId = LinkedHashMap<String, ThemeModeEngine.CustomThemeDictionary>()
                localList.forEach { byId[it.id] = it }
                cloudList.forEach { cloud ->
                    val existing = byId[cloud.id]
                    if (existing == null || cloud.updatedAtEpochMs > existing.updatedAtEpochMs) {
                        byId[cloud.id] = cloud
                    }
                }
                val merged = byId.values.sortedByDescending { it.updatedAtEpochMs }.take(50)
                writeAtomic(customThemesFile, encodeCustomThemeDictionaries(merged).toString(2))
                mergedSections++
            }
        }

        // 6. Optional settings restore
        if (overwriteSettings) {
            o.optJSONObject("quickPlay")?.let { qp ->
                writeAtomic(quickPlayFile, qp.toString(2))
                mergedSections++
            }
            o.optJSONObject("accessibility")?.let { acc ->
                writeAtomic(File(rootDir, "accessibility_settings.json"), acc.toString(2))
                mergedSections++
            }
            o.optJSONArray("overrides")?.let { ov ->
                writeAtomic(overridesFile, ov.toString(2))
                mergedSections++
            }
        }
        mergedSections
    }

    /**
     * Gives matches played on the account owner's other phones to [localPlayerId], in place. Every install has
     * its own player id, so without this the restored matches would count toward nobody's stats.
     */
    private fun claimRestoredHistory(entries: Collection<JSONObject>, backupPlayerId: String, localPlayerId: String) {
        fun unclaimedIds(): List<JSONObject> = entries.mapNotNull { it.optJSONObject("pids") }
            .filter { pids -> pids.keys().asSequence().none { pids.optString(it) == localPlayerId } }
        fun claim(oldId: String) = unclaimedIds().forEach { pids ->
            pids.keys().asSequence().toList().filter { pids.optString(it) == oldId }.forEach { pids.put(it, localPlayerId) }
        }
        if (backupPlayerId.isNotBlank()) claim(backupPlayerId)
        // Older backups don't say whose they are, but their owner is the one person in every match.
        unclaimedIds()
            .map { pids -> pids.keys().asSequence().map { pids.optString(it) }.filter(PLAYER_KEY::matches).toSet() }
            .reduceOrNull { common, ids -> common intersect ids }
            ?.singleOrNull()
            ?.let(::claim)
    }

    private fun writeAtomic(target: File, content: String, ownerOnly: Boolean = false) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content)
        if (ownerOnly) restrictToOwner(tmp, isDir = false)
        if (!tmp.renameTo(target)) {
            target.writeText(content)
            try { tmp.delete() } catch (_: Throwable) {}
        }
        if (ownerOnly) restrictToOwner(target, isDir = false)
    }

    companion object {
        const val MAX_SAVED_IN_PROGRESS_MATCHES = 8
        private const val MAX_APPLIED_ACHIEVEMENT_UPDATES = 64
        private const val MAX_JSON_FILE_BYTES = 16L * 1024L * 1024L
        private val COOP_WIN_REASON = Regex("Team reached \\d+ points!")

        /** What a saved match needs for its replay and exports, but not for its result or the stats. */
        private val REPLAY_DETAIL_KEYS = listOf(
            "board", "turnSummaries", "playRecords", "nonPlayRecords", "initialBag", "rulesetSnap",
            "seatsSnap", "missedPlays", "scoreAdj", "removed", "shiftHistory"
        )

        private const val MAX_IMPORT_BACKUP_CHARS = 10 * 1024 * 1024
        private const val MAX_SMALL_FILE_BYTES = 256L * 1024L
        private val PLAYER_KEY = Regex("[0-9a-fA-F]{64,}")
        private const val SECRET_PROFILE_PRIV_KEY = "profile_private_key_hex"
        private const val SECRET_TURN_CRED = "turn_credential"

        private fun encodeSeat(seat: PlayerSeat): JSONObject = JSONObject().apply {
            put("idx", seat.seatIndex)
            put("id", seat.playerId)
            put("name", seat.displayName)
            put("kind", seat.kind.name)
            seat.aiTier?.let { put("tier", it) }
            seat.aiRunnerPeerId?.let { put("runner", it) }
            put("style", seat.aiStyle.name)
            if (seat.controlScope != SeatControlScope.THIS_DEVICE) put("scope", seat.controlScope.name)
        }

        private fun decodeSeat(so: JSONObject): PlayerSeat = PlayerSeat(
            seatIndex = so.getInt("idx"),
            playerId = so.getString("id"),
            displayName = so.getString("name"),
            kind = PlayerKind.valueOf(so.getString("kind")),
            aiTier = if (so.has("tier")) so.getInt("tier") else null,
            aiRunnerPeerId = so.optString("runner").takeIf { it.isNotEmpty() },
            aiStyle = runCatching { AiStyle.valueOf(so.optString("style", AiStyle.BALANCED.name)) }
                .getOrDefault(AiStyle.BALANCED),
            controlScope = runCatching {
                SeatControlScope.valueOf(so.optString("scope", SeatControlScope.THIS_DEVICE.name))
            }.getOrDefault(SeatControlScope.THIS_DEVICE)
        )

        private fun encodeScoreAdjustments(list: List<ScoreAdjustmentRecord>): JSONArray = JSONArray().apply {
            for (a in list) put(JSONObject().put("turn", a.turnNumber).put("seat", a.seatIndex).put("delta", a.delta))
        }

        private fun decodeScoreAdjustments(arr: JSONArray?): List<ScoreAdjustmentRecord> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                ScoreAdjustmentRecord(o.optInt("turn"), o.optInt("seat"), o.optInt("delta"))
            }
        }

        private fun encodeRemovedTiles(list: List<RemovedTileRecord>): JSONArray = JSONArray().apply {
            for (r in list) {
                put(
                    JSONObject()
                        .put("turn", r.removedOnTurn)
                        .put("x", r.placed.coord.x)
                        .put("y", r.placed.coord.y)
                        .put("placedOn", r.placed.placedOnTurn)
                        .put("tile", encodeTile(r.placed.tile))
                )
            }
        }

        private fun decodeRemovedTiles(arr: JSONArray?): List<RemovedTileRecord> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val tile = o.optJSONObject("tile")?.let { runCatching { decodeTile(it) }.getOrNull() } ?: return@mapNotNull null
                RemovedTileRecord(
                    removedOnTurn = o.optInt("turn"),
                    placed = PlacedTile(Coord(o.optInt("x"), o.optInt("y")), tile, o.optInt("placedOn"))
                )
            }
        }

        private fun encodeTile(tile: Tile): JSONObject = JSONObject().apply {
            put("id", tile.id)
            put("sym", tile.symbol)
            put("pts", tile.points)
            put("blk", tile.isBlank)
            tile.assignedBlankSymbol?.let { put("asgn", it) }
        }

        private fun decodeTile(o: JSONObject): Tile = Tile(
            id = o.getInt("id"),
            symbol = o.getString("sym"),
            points = o.getInt("pts"),
            isBlank = o.optBoolean("blk", false),
            assignedBlankSymbol = o.optString("asgn").takeIf { it.isNotEmpty() }
        )

        private fun encodeBoard(board: Board): JSONObject = JSONObject().apply {
            put("w", board.width)
            put("h", board.height)
            put("wrapH", board.topology.wrapHorizontal)
            put("wrapV", board.topology.wrapVertical)
            put("bonuses", JSONArray().apply {
                for ((coord, bonus) in board.bonusSquares) {
                    if (bonus != BonusSquareType.NONE) {
                        put(JSONObject().apply { put("x", coord.x); put("y", coord.y); put("b", bonus.name) })
                    }
                }
            })
            put("tiles", JSONArray().apply {
                for ((coord, placed) in board.placedTiles) {
                    put(encodeTile(placed.tile).apply {
                        put("x", coord.x)
                        put("y", coord.y)
                        put("turn", placed.placedOnTurn)
                    })
                }
            })
        }

        private fun decodeBoard(o: JSONObject): Board {
            val w = o.getInt("w")
            val h = o.getInt("h")
            val topology = BoardTopology(o.optBoolean("wrapH", false), o.optBoolean("wrapV", false))
            val bonuses = HashMap<Coord, BonusSquareType>()
            o.optJSONArray("bonuses")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val bo = arr.getJSONObject(i)
                    bonuses[Coord(bo.getInt("x"), bo.getInt("y"))] = BonusSquareType.valueOf(bo.getString("b"))
                }
            }
            val placed = HashMap<Coord, PlacedTile>()
            o.optJSONArray("tiles")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val to = arr.getJSONObject(i)
                    val coord = Coord(to.getInt("x"), to.getInt("y"))
                    placed[coord] = PlacedTile(coord, decodeTile(to), to.optInt("turn", 0))
                }
            }
            return Board(
                width = w,
                height = h,
                topology = topology,
                startZone = StartZone.forDimensions(w, h),
                bonusSquares = bonuses,
                placedTiles = placed
            )
        }

        private fun encodeTurnHistory(records: List<TurnRecord>): JSONArray = JSONArray().apply {
            for (rec in records) {
                put(JSONObject().apply {
                    put("turn", rec.turnNumber)
                    put("seat", rec.seatIndex)
                    put("pid", rec.playerId)
                    put("delta", rec.scoreDelta)
                    put("ts", rec.timestampEpochMs)
                    if (rec.signatureHex.isNotEmpty()) put("sig", rec.signatureHex)
                    when (val a = rec.action) {
                        is TurnAction.PlayWords -> {
                            put("kind", "PLAY")
                            put("placements", JSONArray().apply {
                                for (p in a.placements) {
                                    put(JSONObject().apply {
                                        put("x", p.coord.x); put("y", p.coord.y); put("id", p.tileId)
                                        p.assignedBlankSymbol?.let { put("asgn", it) }
                                    })
                                }
                            })
                            if (a.chosenLoopStarts.isNotEmpty()) {
                                put("loops", JSONObject().apply { a.chosenLoopStarts.forEach { (k, v) -> put(k, v) } })
                            }
                            if (a.blankExchanges.isNotEmpty()) {
                                put("bx", JSONArray().apply {
                                    for (ex in a.blankExchanges) {
                                        put(JSONObject().apply {
                                            put("x", ex.boardCoord.x)
                                            put("y", ex.boardCoord.y)
                                            put("id", ex.rackTileId)
                                        })
                                    }
                                })
                            }
                        }
                        is TurnAction.TileSwap -> {
                            put("kind", "SWAP")
                            put("swapIds", JSONArray(a.tileIds))
                        }
                        is TurnAction.Pass -> put("kind", "PASS")
                        is TurnAction.Resign -> put("kind", "RESIGN")
                    }
                    if (rec.formedWords.isNotEmpty()) {
                        put("words", JSONArray().apply {
                            for (fw in rec.formedWords) {
                                put(JSONObject().apply {
                                    put("w", fw.word)
                                    put("axis", fw.axis.name)
                                    put("score", fw.score)
                                    put("loop", fw.isClosedLoop)
                                    if (fw.isReversed) put("rev", true)
                                    if (fw.bidirectionalBonus != BidirectionalWordBonus.NONE) put("bb", fw.bidirectionalBonus.name)
                                    if (!fw.reverseWord.isNullOrEmpty()) put("rw", fw.reverseWord)
                                    put("coords", JSONArray().apply {
                                        for (c in fw.coords) put(JSONObject().apply { put("x", c.x); put("y", c.y) })
                                    })
                                    if (fw.tileSnapshots.isNotEmpty()) {
                                        put("tiles", JSONArray().apply {
                                            for (ts in fw.tileSnapshots) {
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
                })
            }
        }

        private fun decodeTurnHistory(arr: JSONArray): List<TurnRecord> = buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val action: TurnAction = when (o.optString("kind", "PASS")) {
                    "PLAY" -> {
                        val placements = buildList {
                            val pa = o.optJSONArray("placements") ?: JSONArray()
                            for (j in 0 until pa.length()) {
                                val po = pa.getJSONObject(j)
                                add(
                                    TilePlacementInput(
                                        coord = Coord(po.getInt("x"), po.getInt("y")),
                                        tileId = po.optInt("id", 0),
                                        assignedBlankSymbol = po.optString("asgn").takeIf { it.isNotEmpty() }
                                    )
                                )
                            }
                        }
                        val loops = buildMap {
                            o.optJSONObject("loops")?.let { lo -> lo.keys().forEach { put(it, lo.getInt(it)) } }
                        }
                        val blankExchanges = buildList {
                            o.optJSONArray("bx")?.let { ba ->
                                for (j in 0 until ba.length()) {
                                    val bo = ba.getJSONObject(j)
                                    add(BlankExchange(Coord(bo.getInt("x"), bo.getInt("y")), bo.getInt("id")))
                                }
                            }
                        }
                        TurnAction.PlayWords(placements, loops, blankExchanges)
                    }
                    "SWAP" -> {
                        val ids = buildList {
                            val sa = o.optJSONArray("swapIds") ?: JSONArray()
                            for (j in 0 until sa.length()) add(sa.getInt(j))
                        }
                        TurnAction.TileSwap(ids)
                    }
                    "RESIGN" -> TurnAction.Resign
                    else -> TurnAction.Pass
                }
                val words = buildList {
                    val wa = o.optJSONArray("words") ?: JSONArray()
                    for (j in 0 until wa.length()) {
                        val wo = wa.getJSONObject(j)
                        val coords = buildList {
                            val ca = wo.optJSONArray("coords") ?: JSONArray()
                            for (k in 0 until ca.length()) {
                                val co = ca.getJSONObject(k)
                                add(Coord(co.getInt("x"), co.getInt("y")))
                            }
                        }
                        val tileSnaps = buildList {
                            wo.optJSONArray("tiles")?.let { ta ->
                                for (k in 0 until ta.length()) {
                                    val to = ta.getJSONObject(k)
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
                        add(
                            FormedWord(
                                word = wo.getString("w"),
                                axis = runCatching { Axis.valueOf(wo.getString("axis")) }.getOrDefault(Axis.HORIZONTAL),
                                coords = coords,
                                score = wo.getInt("score"),
                                isClosedLoop = wo.optBoolean("loop", false),
                                isReversed = wo.optBoolean("rev", false),
                                bidirectionalBonus = runCatching {
                                    BidirectionalWordBonus.valueOf(wo.optString("bb", BidirectionalWordBonus.NONE.name))
                                }.getOrDefault(BidirectionalWordBonus.NONE),
                                reverseWord = wo.optString("rw").takeIf { it.isNotEmpty() },
                                tileSnapshots = tileSnaps
                            )
                        )
                    }
                }
                add(
                    TurnRecord(
                        turnNumber = o.getInt("turn"),
                        seatIndex = o.getInt("seat"),
                        playerId = o.optString("pid", ""),
                        action = action,
                        formedWords = words,
                        scoreDelta = o.optInt("delta", 0),
                        timestampEpochMs = o.optLong("ts", 0L),
                        signatureHex = o.optString("sig", "")
                    )
                )
            }
        }

        fun encodeActiveMatchSnapshot(snapshot: ActiveMatchSnapshot): JSONObject {
            val s = snapshot.state
            return JSONObject().apply {
                put("v", 1)
                put("savedAt", snapshot.savedEpochMs)
                put("matchId", s.matchId)
                put("ruleset", WireCodec.encodeRuleset(s.ruleset))
                put("board", encodeBoard(s.board))
                put("seats", JSONArray().apply {
                    for (seat in s.seats) {
                        put(JSONObject().apply {
                            put("idx", seat.seatIndex)
                            put("id", seat.playerId)
                            put("name", seat.displayName)
                            put("kind", seat.kind.name)
                            seat.aiTier?.let { put("tier", it) }
                            seat.aiRunnerPeerId?.let { put("runner", it) }
                            put("style", seat.aiStyle.name)
                            if (seat.controlScope != SeatControlScope.THIS_DEVICE) put("scope", seat.controlScope.name)
                        })
                    }
                })
                put("scores", JSONObject().apply { s.scores.forEach { (k, v) -> put(k.toString(), v) } })
                put("racks", JSONObject().apply {
                    s.racks.forEach { (seatIdx, tiles) ->
                        put(seatIdx.toString(), JSONArray().apply { tiles.forEach { put(encodeTile(it)) } })
                    }
                })
                put("rackCounts", JSONObject().apply { s.rackCounts.forEach { (k, v) -> put(k.toString(), v) } })
                put("bagCount", s.remainingBagCount)
                put("activeSeat", s.activeSeatIndex)
                put("turnNumber", s.turnNumber)
                put("scoreless", s.consecutiveScorelessTurns)
                put("resigned", JSONArray(s.resignedSeats.toList()))
                put("history", encodeTurnHistory(s.turnHistory))
                put("ovId", s.activeOverrides.id)
                put("ovName", s.activeOverrides.name)
                put("ovAdded", JSONArray(s.activeOverrides.addedWords.toList()))
                put("ovBanned", JSONArray(s.activeOverrides.bannedWords.toList()))
                put("clocks", JSONObject().apply { s.remainingClockMillis.forEach { (k, v) -> put(k.toString(), v) } })
                put("status", s.status.name)
                s.endReason?.let { put("endReason", it) }
                s.endCode?.let { put("endCode", it.name) }
                s.endActorName?.let { put("endActor", it) }
                put("bagTiles", JSONArray().apply { snapshot.remainingBagTiles.forEach { put(encodeTile(it)) } })
                if (snapshot.initialBagTiles.isNotEmpty()) {
                    put("initialBagTiles", JSONArray().apply { snapshot.initialBagTiles.forEach { put(encodeTile(it)) } })
                }
                if (snapshot.isReplay) put("isReplay", true)
                if (snapshot.usedHints) put("usedHints", true)
                put("connMode", snapshot.connectionModeName)
                snapshot.dailyIsoDate?.let { put("dailyIsoDate", it) }
                s.bagSeed?.let { put("bagSeed", it) }
                snapshot.localRemoteSeatIndex?.let { put("localRemoteSeat", it) }
                if (s.eloFrozen) put("eloFrozen", true)
                s.eloFreezeReason?.let { put("eloFreezeReason", it) }
                if (s.handicapLastTriggeredTurnBySeat.isNotEmpty()) {
                    put("handicapLastTurn", JSONObject().apply {
                        s.handicapLastTriggeredTurnBySeat.forEach { (k, v) -> put(k.toString(), v) }
                    })
                }
                if (s.nextHandicapTileId != 100_000) put("nextHandicapTileId", s.nextHandicapTileId)
                s.pendingBoardShift?.let { ps ->
                    put("pendingShift", JSONObject().apply {
                        put("axis", ps.axis.name)
                        put("idx", ps.index)
                        put("dir", ps.direction.name)
                        put("trig", ps.triggerAfterTurnNumber)
                        if (ps.kind != ShiftKind.LINE) put("kind", ps.kind.name)
                        if (ps.isRing) {
                            put("rx", ps.ringMinX)
                            put("ry", ps.ringMinY)
                            put("rs", ps.ringSize)
                        }
                    })
                }
                s.lastBoardShift?.let { ls ->
                    put("lastShift", encodeExecutedBoardShift(ls))
                }
                if (s.shiftHistory.isNotEmpty()) {
                    put("shiftHistory", JSONArray().apply {
                        s.shiftHistory.forEach { put(encodeExecutedBoardShift(it)) }
                    })
                }
                if (s.scoreAdjustments.isNotEmpty()) put("scoreAdj", encodeScoreAdjustments(s.scoreAdjustments))
                s.pendingChallenge?.let { pc ->
                    put("pendingChallenge", JSONObject().apply {
                        put("turn", pc.turnNumber)
                        put("mover", pc.moverSeatIndex)
                        put("coords", JSONArray().apply {
                            pc.placedCoords.forEach { c -> put(JSONObject().put("x", c.x).put("y", c.y)) }
                        })
                        put("played", JSONArray().apply { pc.playedTiles.forEach { put(encodeTile(it)) } })
                        put("drawn", JSONArray().apply { pc.drawnReplacementTiles.forEach { put(encodeTile(it)) } })
                        put("delta", pc.scoreDelta)
                        put("words", JSONArray(pc.formedWords))
                        put("unverified", JSONArray(pc.unverifiedWords))
                        pc.boardBeforePlay?.let { put("boardBefore", encodeBoard(it)) }
                        pc.moverRackBeforePlay?.let { rack ->
                            put("rackBefore", JSONArray().apply { rack.forEach { put(encodeTile(it)) } })
                        }
                        pc.moverRackCountBeforePlay?.let { put("rackCountBefore", it) }
                        pc.pendingBoardShiftBeforePlay?.let { ps ->
                            put("pendingShiftBefore", JSONObject().apply {
                                put("axis", ps.axis.name)
                                put("idx", ps.index)
                                put("dir", ps.direction.name)
                                put("trig", ps.triggerAfterTurnNumber)
                                if (ps.kind != ShiftKind.LINE) put("kind", ps.kind.name)
                                if (ps.isRing) {
                                    put("rx", ps.ringMinX)
                                    put("ry", ps.ringMinY)
                                    put("rs", ps.ringSize)
                                }
                            })
                        }
                        pc.lastBoardShiftBeforePlay?.let { put("lastShiftBefore", encodeExecutedBoardShift(it)) }
                        pc.shiftHistorySizeBeforePlay?.let { put("shiftHistSizeBefore", it) }
                        pc.handicapGrantSeatIndex?.let { put("hcSeat", it) }
                        pc.handicapGrantTileId?.let { put("hcTile", it) }
                        pc.handicapPrevTriggeredTurn?.let { put("hcPrevTurn", it) }
                    })
                }
            }
        }

        private fun encodeExecutedBoardShift(ls: ExecutedBoardShift): JSONObject = JSONObject().apply {
            put("axis", ls.axis.name)
            put("idx", ls.index)
            put("dir", ls.direction.name)
            put("exec", ls.executedAfterTurnNumber)
            if (ls.kind != ShiftKind.LINE) put("kind", ls.kind.name)
            if (ls.isRing) {
                put("rx", ls.ringMinX)
                put("ry", ls.ringMinY)
                put("rs", ls.ringSize)
            }
            if (ls.movedTileCoords.isNotEmpty()) {
                put("moved", JSONArray().apply {
                    ls.movedTileCoords.forEach { c ->
                        put(JSONObject().put("x", c.x).put("y", c.y))
                    }
                })
            }
        }

        private fun decodeExecutedBoardShift(ls: JSONObject): ExecutedBoardShift? {
            val axis = runCatching { Axis.valueOf(ls.getString("axis")) }.getOrNull() ?: return null
            val dir = runCatching { ShiftDirection.valueOf(ls.getString("dir")) }.getOrNull() ?: return null
            val kind = runCatching { ShiftKind.valueOf(ls.optString("kind", ShiftKind.LINE.name)) }
                .getOrDefault(ShiftKind.LINE)
            val moved = buildSet {
                ls.optJSONArray("moved")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val co = arr.getJSONObject(i)
                        add(Coord(co.getInt("x"), co.getInt("y")))
                    }
                }
            }
            return ExecutedBoardShift(
                axis = axis,
                index = ls.getInt("idx"),
                direction = dir,
                executedAfterTurnNumber = ls.getInt("exec"),
                movedTileCoords = moved,
                kind = kind,
                ringMinX = ls.optInt("rx", 0),
                ringMinY = ls.optInt("ry", 0),
                ringSize = ls.optInt("rs", 0)
            )
        }

        fun decodeActiveMatchSnapshot(o: JSONObject, allowFinished: Boolean = false): ActiveMatchSnapshot? = runCatching {
            val ruleset = WireCodec.decodeRuleset(o.getJSONObject("ruleset"))
            val board = decodeBoard(o.getJSONObject("board"))
            val seats = buildList {
                val sa = o.getJSONArray("seats")
                for (i in 0 until sa.length()) {
                    add(decodeSeat(sa.getJSONObject(i)))
                }
            }
            val scores = buildMap { o.getJSONObject("scores").let { n -> n.keys().forEach { put(it.toInt(), n.getInt(it)) } } }
            val racks = buildMap {
                val ro = o.getJSONObject("racks")
                ro.keys().forEach { seatKey ->
                    val arr = ro.getJSONArray(seatKey)
                    put(seatKey.toInt(), (0 until arr.length()).map { decodeTile(arr.getJSONObject(it)) })
                }
            }
            val rackCounts = buildMap { o.getJSONObject("rackCounts").let { n -> n.keys().forEach { put(it.toInt(), n.getInt(it)) } } }
            val resigned = buildSet {
                o.optJSONArray("resigned")?.let { arr -> for (i in 0 until arr.length()) add(arr.getInt(i)) }
            }
            val clocks = buildMap {
                o.optJSONObject("clocks")?.let { n -> n.keys().forEach { put(it.toInt(), n.getLong(it)) } }
            }
            val added = buildSet {
                o.optJSONArray("ovAdded")?.let { a -> for (i in 0 until a.length()) add(a.getString(i)) }
            }
            val banned = buildSet {
                o.optJSONArray("ovBanned")?.let { a -> for (i in 0 until a.length()) add(a.getString(i)) }
            }
            val overrides = WordOverrideList(
                id = o.optString("ovId", ruleset.wordOverrides.id),
                name = o.optString("ovName", ruleset.wordOverrides.name),
                addedWords = added,
                bannedWords = banned
            )
            val bagTiles = buildList {
                val ba = o.optJSONArray("bagTiles") ?: JSONArray()
                for (i in 0 until ba.length()) add(decodeTile(ba.getJSONObject(i)))
            }
            val initialBagTiles = buildList {
                val iba = o.optJSONArray("initialBagTiles") ?: JSONArray()
                for (i in 0 until iba.length()) add(decodeTile(iba.getJSONObject(i)))
            }
            val status = runCatching { MatchStatus.valueOf(o.optString("status", MatchStatus.IN_PROGRESS.name)) }
                .getOrDefault(MatchStatus.IN_PROGRESS)
            if (!allowFinished && status != MatchStatus.IN_PROGRESS && status != MatchStatus.PAUSED_DISCONNECTED) {
                return@runCatching null
            }
            val state = MatchState(
                matchId = o.getString("matchId"),
                ruleset = ruleset,
                board = board,
                seats = seats,
                scores = scores,
                racks = racks,
                rackCounts = rackCounts,
                remainingBagCount = o.getInt("bagCount"),
                activeSeatIndex = o.getInt("activeSeat"),
                turnNumber = o.getInt("turnNumber"),
                consecutiveScorelessTurns = o.optInt("scoreless", 0),
                resignedSeats = resigned,
                turnHistory = o.optJSONArray("history")?.let { decodeTurnHistory(it) } ?: emptyList(),
                activeOverrides = overrides,
                remainingClockMillis = clocks,
                status = status,
                endReason = o.optString("endReason").takeIf { it.isNotEmpty() },
                endCode = o.optString("endCode").takeIf { it.isNotEmpty() }?.let { runCatching { MatchEndCode.valueOf(it) }.getOrNull() },
                endActorName = o.optString("endActor").takeIf { it.isNotEmpty() },
                bagSeed = if (o.has("bagSeed")) o.optLong("bagSeed") else null,
                eloFrozen = o.optBoolean("eloFrozen", ruleset.handicapBlankDeficit > 0),
                eloFreezeReason = o.optString("eloFreezeReason").takeIf { it.isNotEmpty() },
                handicapLastTriggeredTurnBySeat = buildMap {
                    o.optJSONObject("handicapLastTurn")?.let { n -> n.keys().forEach { put(it.toInt(), n.getInt(it)) } }
                },
                nextHandicapTileId = o.optInt("nextHandicapTileId", 100_000),
                pendingBoardShift = o.optJSONObject("pendingShift")?.let { ps ->
                    val axis = runCatching { Axis.valueOf(ps.getString("axis")) }.getOrNull()
                    val dir = runCatching { ShiftDirection.valueOf(ps.getString("dir")) }.getOrNull()
                    val kind = runCatching { ShiftKind.valueOf(ps.optString("kind", ShiftKind.LINE.name)) }.getOrDefault(ShiftKind.LINE)
                    if (axis != null && dir != null) {
                        ScheduledBoardShift(
                            axis = axis,
                            index = ps.getInt("idx"),
                            direction = dir,
                            triggerAfterTurnNumber = ps.getInt("trig"),
                            kind = kind,
                            ringMinX = ps.optInt("rx", 0),
                            ringMinY = ps.optInt("ry", 0),
                            ringSize = ps.optInt("rs", 0)
                        )
                    } else null
                } ?: if (ruleset.isShiftyMode) {
                    com.competitivewords.core.engine.ShiftyBoardEngine.pickNextShift(
                        board = board,
                        matchId = o.getString("matchId"),
                        ruleset = ruleset,
                        triggerAfterTurnNumber = o.getInt("turnNumber") + ruleset.shiftyIntervalTurns - 1,
                        previousShift = null
                    )
                } else null,
                lastBoardShift = o.optJSONObject("lastShift")?.let { decodeExecutedBoardShift(it) },
                shiftHistory = o.optJSONArray("shiftHistory")?.let { arr ->
                    (0 until arr.length()).mapNotNull { idx ->
                        arr.optJSONObject(idx)?.let { decodeExecutedBoardShift(it) }
                    }
                }.orEmpty(),
                scoreAdjustments = decodeScoreAdjustments(o.optJSONArray("scoreAdj")),
                pendingChallenge = o.optJSONObject("pendingChallenge")?.let { pc ->
                    val coords = buildList {
                        pc.optJSONArray("coords")?.let { arr ->
                            for (i in 0 until arr.length()) {
                                val co = arr.getJSONObject(i)
                                add(Coord(co.getInt("x"), co.getInt("y")))
                            }
                        }
                    }
                    val played = buildList {
                        pc.optJSONArray("played")?.let { arr ->
                            for (i in 0 until arr.length()) add(decodeTile(arr.getJSONObject(i)))
                        }
                    }
                    val drawn = buildList {
                        pc.optJSONArray("drawn")?.let { arr ->
                            for (i in 0 until arr.length()) add(decodeTile(arr.getJSONObject(i)))
                        }
                    }
                    val words = buildList {
                        pc.optJSONArray("words")?.let { arr ->
                            for (i in 0 until arr.length()) add(arr.getString(i))
                        }
                    }
                    val unverified = buildList {
                        pc.optJSONArray("unverified")?.let { arr ->
                            for (i in 0 until arr.length()) add(arr.getString(i))
                        }
                    }
                    val boardBefore = pc.optJSONObject("boardBefore")?.let { decodeBoard(it) }
                    val rackBefore = pc.optJSONArray("rackBefore")?.let { arr ->
                        (0 until arr.length()).map { decodeTile(arr.getJSONObject(it)) }
                    }
                    val rackCountBefore = if (pc.has("rackCountBefore")) pc.getInt("rackCountBefore") else null
                    val pendingShiftBefore = pc.optJSONObject("pendingShiftBefore")?.let { ps ->
                        val axis = runCatching { Axis.valueOf(ps.getString("axis")) }.getOrNull()
                        val dir = runCatching { ShiftDirection.valueOf(ps.getString("dir")) }.getOrNull()
                        val kind = runCatching { ShiftKind.valueOf(ps.optString("kind", ShiftKind.LINE.name)) }.getOrDefault(ShiftKind.LINE)
                        if (axis != null && dir != null) {
                            ScheduledBoardShift(
                                axis = axis,
                                index = ps.getInt("idx"),
                                direction = dir,
                                triggerAfterTurnNumber = ps.getInt("trig"),
                                kind = kind,
                                ringMinX = ps.optInt("rx", 0),
                                ringMinY = ps.optInt("ry", 0),
                                ringSize = ps.optInt("rs", 0)
                            )
                        } else null
                    }
                    val lastShiftBefore = pc.optJSONObject("lastShiftBefore")?.let { decodeExecutedBoardShift(it) }
                    val shiftHistSizeBefore = if (pc.has("shiftHistSizeBefore")) pc.getInt("shiftHistSizeBefore") else null
                    PendingChallenge(
                        turnNumber = pc.getInt("turn"),
                        moverSeatIndex = pc.getInt("mover"),
                        placedCoords = coords,
                        playedTiles = played,
                        drawnReplacementTiles = drawn,
                        scoreDelta = pc.optInt("delta", 0),
                        formedWords = words,
                        unverifiedWords = unverified,
                        boardBeforePlay = boardBefore,
                        moverRackBeforePlay = rackBefore,
                        moverRackCountBeforePlay = rackCountBefore,
                        pendingBoardShiftBeforePlay = pendingShiftBefore,
                        lastBoardShiftBeforePlay = lastShiftBefore,
                        shiftHistorySizeBeforePlay = shiftHistSizeBefore,
                        handicapGrantSeatIndex = if (pc.has("hcSeat")) pc.getInt("hcSeat") else null,
                        handicapGrantTileId = if (pc.has("hcTile")) pc.getInt("hcTile") else null,
                        handicapPrevTriggeredTurn = if (pc.has("hcPrevTurn")) pc.getInt("hcPrevTurn") else null
                    )
                }
            )
            ActiveMatchSnapshot(
                state = state,
                remainingBagTiles = bagTiles,
                savedEpochMs = o.optLong("savedAt", 0L),
                initialBagTiles = initialBagTiles,
                isReplay = o.optBoolean("isReplay", false),
                usedHints = o.optBoolean("usedHints", false),
                connectionModeName = o.optString("connMode", "PASS_AND_PLAY").ifBlank { "PASS_AND_PLAY" },
                dailyIsoDate = o.optString("dailyIsoDate", "").takeIf { it.isNotBlank() },
                localRemoteSeatIndex = if (o.has("localRemoteSeat")) o.optInt("localRemoteSeat") else null
            )
        }.getOrNull()
    }
}
