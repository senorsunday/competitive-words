package com.competitivewords.core.engine

import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.platform.CorePlatform
import com.competitivewords.core.tiles.LanguageRegistry
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Speed Blitz / Time Attack solo mode.
 *
 * A continuous 2-minute solo run on an 11×11 board where every valid word played immediately
 * refills your rack from an endless tile stream and adds bonus seconds to the clock.
 * Playing quickly within 15 seconds builds a speed streak score multiplier up to ×2.0!
 */
object SpeedBlitzEngine {

    const val BOARD_SIZE = 11
    const val RACK_SIZE = 7
    const val INITIAL_CLOCK_MS = 120_000L
    const val DUMP_RACK_PENALTY_MS = 8_000L
    const val STREAK_WINDOW_MS = 15_000L

    data class BlitzSession(
        val seed: Long,
        val languageCode: String,
        val matchState: MatchState,
        val tileQueue: List<Tile>,
        val nextTileId: Int,
        val remainingMillis: Long = INITIAL_CLOCK_MS,
        val elapsedMillis: Long = 0L,
        val lastPlayElapsedMillis: Long? = null,
        val currentStreak: Int = 0,
        val bestStreak: Int = 0,
        val wordsPlayed: List<String> = emptyList(),
        val bestWord: String = "",
        val bestWordScore: Int = 0,
        val totalBonusSecondsAdded: Int = 0,
        val lastBonusSeconds: Int = 0,
        val isPaused: Boolean = false,
        val isFinished: Boolean = false
    ) {
        val score: Int get() = matchState.scores[0] ?: 0
        val rack: List<Tile> get() = matchState.racks[0].orEmpty()
        val streakMultiplier: Double
            get() = when {
                currentStreak >= 4 -> 2.0
                currentStreak == 3 -> 1.5
                currentStreak == 2 -> 1.25
                else -> 1.0
            }
    }

    fun startNew(
        languageCode: String,
        lexiconRefs: List<LexiconRef> = emptyList(),
        seed: Long = CorePlatform.currentTimeMillis()
    ): BlitzSession {
        val cleanLang = if (languageCode in LanguageRegistry.ALL_LANGUAGES) languageCode else "en"
        val ruleset = Ruleset(
            id = "speed-blitz",
            name = "Speed Blitz",
            boardWidth = BOARD_SIZE,
            boardHeight = BOARD_SIZE,
            topology = BoardTopology(false, false),
            bonusLayout = BonusLayoutSpec(kind = BonusLayoutKind.SCALED_CLASSIC, seed = seed),
            languageCodes = listOf(cleanLang),
            lexiconRefs = lexiconRefs,
            rackSize = RACK_SIZE,
            fullRackBonus = 50,
            minBagSizeForSwap = 1
        )
        val (batch, nextId) = generateBagBatch(cleanLang, 1, Random(seed))
        val rack = batch.take(RACK_SIZE)
        val rest = batch.drop(RACK_SIZE)
        val seats = listOf(PlayerSeat(0, "solo-blitz", "You", PlayerKind.HUMAN))
        val state = MatchEngine.createInitialState(
            matchId = "blitz-$seed",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to rack),
            initialRackCounts = mapOf(0 to rack.size),
            remainingBagCount = rest.size
        )
        return BlitzSession(
            seed = seed,
            languageCode = cleanLang,
            matchState = state,
            tileQueue = rest,
            nextTileId = nextId
        )
    }

    private fun generateBagBatch(languageCode: String, startId: Int, rng: Random): Pair<List<Tile>, Int> {
        val profile = LanguageRegistry.get(languageCode)
        var id = startId
        val tiles = profile.distribution.expandToBagTiles().map {
            Tile(id = id++, symbol = it.symbol, points = it.points, isBlank = it.isBlank)
        }.shuffled(rng)
        return tiles to id
    }

    fun tick(session: BlitzSession, deltaMillis: Long): BlitzSession {
        if (session.isFinished || session.isPaused || deltaMillis <= 0L) return session
        val nextRem = (session.remainingMillis - deltaMillis).coerceAtLeast(0L)
        val nextElapsed = session.elapsedMillis + deltaMillis
        val timedOut = nextRem <= 0L
        val streakBroken = session.lastPlayElapsedMillis != null &&
            (nextElapsed - session.lastPlayElapsedMillis) > STREAK_WINDOW_MS
        return session.copy(
            remainingMillis = nextRem,
            elapsedMillis = nextElapsed,
            currentStreak = if (streakBroken) 0 else session.currentStreak,
            isFinished = timedOut
        )
    }

    fun previewPlay(
        session: BlitzSession,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon
    ): MatchEngine.MovePreviewResult {
        if (session.isFinished) {
            return MatchEngine.MovePreviewResult.Invalid("Time is up!", code = MatchEngine.InvalidMoveCode.MATCH_NOT_IN_PROGRESS)
        }
        return MatchEngine.previewPlay(session.matchState, 0, TurnAction.PlayWords(placements), lexicon)
    }

    fun applyPlay(
        session: BlitzSession,
        placements: List<TilePlacementInput>,
        lexicon: CompositeLexicon
    ): BlitzSession {
        if (session.isFinished) return session
        val action = TurnAction.PlayWords(placements)
        val preview = MatchEngine.previewPlay(session.matchState, 0, action, lexicon)
        if (preview !is MatchEngine.MovePreviewResult.Valid) return session

        // Ensure endless tile stream
        var queue = session.tileQueue
        var nextId = session.nextTileId
        if (queue.size < RACK_SIZE + 8) {
            val (extra, updatedId) = generateBagBatch(session.languageCode, nextId, Random(session.seed + nextId * 17L))
            queue = queue + extra
            nextId = updatedId
        }
        val drawn = queue.take(placements.size)
        val remaining = queue.drop(placements.size)

        val withinWindow = session.lastPlayElapsedMillis != null &&
            (session.elapsedMillis - session.lastPlayElapsedMillis) <= STREAK_WINDOW_MS
        val nextStreak = if (withinWindow) session.currentStreak + 1 else 1
        val multiplier = when {
            nextStreak >= 4 -> 2.0
            nextStreak == 3 -> 1.5
            nextStreak == 2 -> 1.25
            else -> 1.0
        }

        val rawNextState = MatchEngine.applyPlayWords(
            // The queue may have just been refilled, so the base engine must see its current size.
            state = session.matchState.copy(remainingBagCount = queue.size),
            seatIndex = 0,
            action = action,
            lexicon = lexicon,
            drawnReplacementTiles = drawn
        )
        val bonusFromStreak = ((preview.totalScore * multiplier).roundToInt() - preview.totalScore).coerceAtLeast(0)
        val adjustedScore = (rawNextState.scores[0] ?: 0) + bonusFromStreak
        val finalState = rawNextState.copy(scores = mapOf(0 to adjustedScore))

        val awardedSeconds = 3 + maxOf(0, placements.size - 2) * 2 + if (preview.fullRackBonusAwarded > 0) 12 else 0
        val nextRemainingMillis = (session.remainingMillis + awardedSeconds * 1000L).coerceAtMost(300_000L)
        // Report only the time the capped clock actually gained.
        val bonusSeconds = ((nextRemainingMillis - session.remainingMillis).coerceAtLeast(0L) / 1000L).toInt()
        // "Best Word" compares single words; streak and full-rack bonuses stay in the turn score.
        val topWord = preview.formedWords.maxByOrNull { it.score }
        val topWordScore = topWord?.score ?: 0
        val nextBestWord = if (topWord != null && topWordScore > session.bestWordScore) topWord.word else session.bestWord
        val nextBestScore = maxOf(session.bestWordScore, topWordScore)

        return session.copy(
            matchState = finalState,
            tileQueue = remaining,
            nextTileId = nextId,
            remainingMillis = nextRemainingMillis,
            lastPlayElapsedMillis = session.elapsedMillis,
            currentStreak = nextStreak,
            bestStreak = maxOf(session.bestStreak, nextStreak),
            wordsPlayed = session.wordsPlayed + preview.formedWords.map { it.word },
            bestWord = nextBestWord,
            bestWordScore = nextBestScore,
            totalBonusSecondsAdded = session.totalBonusSecondsAdded + bonusSeconds,
            lastBonusSeconds = bonusSeconds
        )
    }

    fun dumpRack(session: BlitzSession): BlitzSession {
        if (session.isFinished) return session
        var queue = session.tileQueue
        var nextId = session.nextTileId
        if (queue.size < RACK_SIZE + 8) {
            val (extra, updatedId) = generateBagBatch(session.languageCode, nextId, Random(session.seed + nextId * 29L))
            queue = queue + extra
            nextId = updatedId
        }
        val newRack = queue.take(RACK_SIZE)
        val nextQueue = queue.drop(RACK_SIZE)
        val nextRem = (session.remainingMillis - DUMP_RACK_PENALTY_MS).coerceAtLeast(0L)
        val nextState = session.matchState.copy(
            racks = mapOf(0 to newRack),
            rackCounts = mapOf(0 to newRack.size),
            remainingBagCount = nextQueue.size
        )
        return session.copy(
            matchState = nextState,
            tileQueue = nextQueue,
            nextTileId = nextId,
            remainingMillis = nextRem,
            currentStreak = 0,
            lastBonusSeconds = -8,
            isFinished = nextRem <= 0L
        )
    }

    fun togglePause(session: BlitzSession): BlitzSession =
        if (session.isFinished) session else session.copy(isPaused = !session.isPaused)

    fun finishEarly(session: BlitzSession): BlitzSession =
        session.copy(isFinished = true, isPaused = false)
}
