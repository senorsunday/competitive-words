package com.competitivewords.core.ai

import com.competitivewords.core.model.TurnAction
import kotlin.random.Random

/**
 * A seeded match [Random] that also records what the AI decided, so a saved match can be replayed exactly.
 *
 * AI searches stop at a wall-clock deadline, so re-running one can pick a different move or use a different
 * number of random draws, and every tile drawn afterwards would differ. When [AiPlayerEngine.decide] is given
 * a tape, the search uses its own generator (one draw from this one, however long it runs) and the chosen
 * action is recorded. Replaying with [startReplay] hands those actions back without searching.
 */
class AiDecisionTape(seed: Long) : Random() {
    private val source = Random(seed)
    private val recorded = ArrayList<TurnAction>()
    private val pending = ArrayDeque<TurnAction>()

    override fun nextBits(bitCount: Int): Int = source.nextBits(bitCount)

    /** Returns the actions decided since the last call, oldest first, and clears them. */
    fun drainRecorded(): List<TurnAction> = recorded.toList().also { recorded.clear() }

    /** Queues [actions] to be returned by the next decisions instead of searching. */
    fun startReplay(actions: List<TurnAction>) {
        pending.clear()
        pending.addAll(actions)
    }

    fun endReplay() = pending.clear()

    /** Decides with a generator split off this one, so the match's own draws never depend on the search. */
    internal fun decide(search: (Random) -> AiPlayerEngine.AiDecision): AiPlayerEngine.AiDecision {
        val searchRng = Random(source.nextLong())
        return recordOrReplay { search(searchRng) }
    }

    /** Like [decide], for callers that seed the search themselves. */
    fun recordOrReplay(search: () -> AiPlayerEngine.AiDecision): AiPlayerEngine.AiDecision {
        val decision = pending.removeFirstOrNull()?.let(::replayed) ?: search()
        recorded += decision.action
        return decision
    }

    private fun replayed(action: TurnAction): AiPlayerEngine.AiDecision {
        val kind = when (action) {
            is TurnAction.PlayWords -> AiPlayerEngine.DecisionKind.PLAY
            is TurnAction.TileSwap -> AiPlayerEngine.DecisionKind.FORCED_SWAP
            else -> AiPlayerEngine.DecisionKind.PASS
        }
        return AiPlayerEngine.AiDecision(action, kind, null, 0, "")
    }
}
