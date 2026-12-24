package com.competitivewords.web

import com.competitivewords.core.ai.AiDecisionTape
import com.competitivewords.core.engine.*
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*

/**
 * Unified active session union covering every Android `:core` game mode natively in WebAssembly.
 */
internal sealed class ActiveSession {
    abstract val lexicon: CompositeLexicon
    abstract val languageCode: String
    /** Drives every random draw after the opening deal, and records AI decisions so saves replay exactly. */
    var sessionRng: AiDecisionTape = AiDecisionTape(0L)

    private var cachedCountLexicon: CompositeLexicon? = null
    private var cachedWordCount: Int = 0

    fun dictionaryWordCount(): Int {
        val current = lexicon
        if (cachedCountLexicon !== current) {
            cachedWordCount = current.totalWordCount()
            cachedCountLexicon = current
        }
        return cachedWordCount
    }

    data class Standard(
        var state: MatchState,
        val bag: MutableList<Tile>,
        override var lexicon: CompositeLexicon,
        override val languageCode: String,
        val dailyIsoDate: String? = null,
        val dailyTheme: String? = null
    ) : ActiveSession()

    data class Duplicate(
        var session: DuplicateMatchEngine.DuplicateSession,
        var lastOutcome: DuplicateMatchEngine.RoundOutcome? = null,
        override var lexicon: CompositeLexicon,
        override val languageCode: String
    ) : ActiveSession()

    data class Special(
        var session: SpecialModesEngine.SpecialModeSession,
        override var lexicon: CompositeLexicon,
        override val languageCode: String
    ) : ActiveSession()

    data class ItemMode(
        var session: ItemModeEngine.ItemModeSession,
        override var lexicon: CompositeLexicon,
        override val languageCode: String
    ) : ActiveSession()

    data class FreeForAll(
        var session: FreeForAllEngine.FreeForAllSession,
        override var lexicon: CompositeLexicon,
        override val languageCode: String
    ) : ActiveSession()

    data class GrowingBoard(
        var session: GrowingBoardEngine.GrowingBoardSession,
        override var lexicon: CompositeLexicon,
        override val languageCode: String,
        var pendingDecayMs: Long = 0L,
        var endedByPlayer: Boolean = false
    ) : ActiveSession()

    data class ClearBag(
        var session: ClearBagSolitaireEngine.ClearBagSession,
        override var lexicon: CompositeLexicon,
        override val languageCode: String
    ) : ActiveSession()

    data class SpeedBlitz(
        var session: SpeedBlitzEngine.BlitzSession,
        override var lexicon: CompositeLexicon,
        override val languageCode: String,
        var endedByPlayer: Boolean = false
    ) : ActiveSession()

    data class DailyPuzzle(
        val spec: DailyPuzzleEngine.DailyPuzzleSpec,
        var lastAttempt: DailyPuzzleEngine.AttemptResult? = null,
        var revealed: Boolean = false,
        override var lexicon: CompositeLexicon,
        override val languageCode: String
    ) : ActiveSession()

    data class DailyBoardClear(
        var session: DailyBoardClearEngine.BoardClearSession,
        override var lexicon: CompositeLexicon,
        override val languageCode: String
    ) : ActiveSession()

    data class DailyBridge(
        var session: DailyBridgeEngine.BridgeSession,
        override var lexicon: CompositeLexicon,
        override val languageCode: String
    ) : ActiveSession()

    data class Gridlock(
        var session: GridlockEngine.GridlockSession,
        override var lexicon: CompositeLexicon,
        override val languageCode: String
    ) : ActiveSession()

    data class RackPractice(
        var subMode: String, // "RACK", "HOOK", "LEAVE", "DECK"
        var practiceMode: RackPracticeEngine.PracticeMode,
        var rackSize: Int,
        var includeBlank: Boolean,
        var challenge: RackPracticeEngine.PracticeChallenge?,
        val foundWords: MutableList<RackPracticeEngine.ScoredPracticeWord> = mutableListOf(),
        var revealed: Boolean = false,
        var lastFeedback: String? = null,
        var hookDrill: RackPracticeEngine.HookDrillChallenge? = null,
        var hookGuessed: Set<String> = emptySet(),
        var hookChecked: Boolean = false,
        var leaveQuiz: RackPracticeEngine.LeaveCoachQuiz? = null,
        var leaveChosenIndex: Int? = null,
        var deckKind: RackPracticeEngine.CuratedDeckKind = RackPracticeEngine.CuratedDeckKind.TWO_LETTER,
        var deckWords: List<String> = emptyList(),
        override var lexicon: CompositeLexicon,
        override val languageCode: String
    ) : ActiveSession()
}
