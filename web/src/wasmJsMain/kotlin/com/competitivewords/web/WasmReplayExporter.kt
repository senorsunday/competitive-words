package com.competitivewords.web

import com.competitivewords.core.engine.DuplicateMatchEngine
import com.competitivewords.core.engine.FreeForAllEngine
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.MatchReplay
import com.competitivewords.core.model.*
import com.competitivewords.core.platform.CorePlatform

/**
 * Pure-Kotlin WebAssembly replay exporter (HTML + JSON) with zero JVM dependencies.
 * Produces a self-contained, interactive turn-by-turn HTML replay file and structured JSON
 * for any active match backed by a [MatchState].
 */
internal object WasmReplayExporter {

    fun export(active: ActiveSession): String {
        val state = extractMatchState(active)
            ?: return WasmJson.obj {
                bool("ok", false)
                str("error", "Replay export is not available for this mode")
            }
        val modeFamily = resolveModeFamily(active)
        val highestWordEntry = state.turnHistory
            .flatMap { it.formedWords }
            .maxByOrNull { it.score }
        val highestWord = highestWordEntry?.word.orEmpty()
        val highestWordScore = highestWordEntry?.score ?: 0
        val exportedAtMs = CorePlatform.currentTimeMillis()
        val safeSlug = state.ruleset.name
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .ifEmpty { "match" }
            .take(36)
        val dateStamp = CorePlatform.todayIsoDate()
        val baseFilename = "competitive-words-$safeSlug-$dateStamp"

        val jsonPayload = buildReplayJson(state, modeFamily, active.languageCode, highestWord, highestWordScore, exportedAtMs)
        val htmlPayload = buildReplayHtml(state, modeFamily, highestWord, highestWordScore, jsonPayload, buildTurnBoardsJson(state))

        return WasmJson.obj {
            bool("ok", true)
            str("baseFilename", baseFilename)
            str("htmlFilename", "$baseFilename-replay.html")
            str("jsonFilename", "$baseFilename.json")
            int("turnCount", state.turnHistory.size)
            str("html", htmlPayload)
            str("json", jsonPayload)
        }
    }

    private fun extractMatchState(active: ActiveSession): MatchState? = when (active) {
        is ActiveSession.Standard -> active.state
        is ActiveSession.Duplicate -> DuplicateMatchEngine.asSyntheticMatchState(active.session)
        is ActiveSession.Special -> active.session.matchState
        is ActiveSession.ItemMode -> ItemModeEngine.asSyntheticMatchState(active.session, active.session.activeSeatIndex)
        is ActiveSession.FreeForAll -> FreeForAllEngine.asSyntheticMatchState(active.session, active.session.humanSeatIndex())
        is ActiveSession.GrowingBoard -> GrowingBoardEngine.asSyntheticMatchState(active.session, active.session.activeSeatIndex)
        is ActiveSession.ClearBag -> active.session.matchState
        is ActiveSession.SpeedBlitz -> active.session.matchState
        is ActiveSession.DailyBridge -> active.session.matchState
        is ActiveSession.DailyPuzzle,
        is ActiveSession.DailyBoardClear,
        is ActiveSession.Gridlock,
        is ActiveSession.RackPractice -> null
    }

    private fun resolveModeFamily(active: ActiveSession): String = when (active) {
        is ActiveSession.Standard -> if (active.dailyIsoDate != null) "DAILY_MATCH" else if (active.state.ruleset.shiftyIntervalTurns > 0) "SHIFTY" else "STANDARD"
        is ActiveSession.Duplicate -> "DUPLICATE"
        is ActiveSession.Special -> active.session.modeKind.name
        is ActiveSession.ItemMode -> "ITEM_MODE"
        is ActiveSession.FreeForAll -> if (active.session.growingBoard) "FFA_GROWING" else "FREE_FOR_ALL"
        is ActiveSession.GrowingBoard -> "GROWING_${active.session.mode.name}"
        is ActiveSession.ClearBag -> "CLEAR_THE_BAG"
        is ActiveSession.SpeedBlitz -> "SPEED_BLITZ"
        is ActiveSession.DailyBridge -> "DAILY_BRIDGE"
        is ActiveSession.DailyPuzzle -> "DAILY_PUZZLE"
        is ActiveSession.DailyBoardClear -> "DAILY_BOARD_CLEAR"
        is ActiveSession.Gridlock -> "GRIDLOCK"
        is ActiveSession.RackPractice -> "RACK_PRACTICE"
    }

    private fun buildReplayJson(
        state: MatchState,
        modeFamily: String,
        languageCode: String,
        highestWord: String,
        highestWordScore: Int,
        exportedAtMs: Long
    ): String {
        val namesBySeat = state.seats.associate { it.seatIndex to it.displayName }
        return WasmJson.obj {
            str("format", "competitive-words-replay-v1")
            long("exportedAtMs", exportedAtMs)
            str("matchId", state.matchId)
            str("modeFamily", modeFamily)
            str("rulesetName", state.ruleset.name)
            str("languageCode", languageCode)
            str("status", state.status.name)
            str("endReason", state.endReason ?: "")
            int("totalTurns", state.turnHistory.size)
            str("highestWord", highestWord)
            int("highestWordScore", highestWordScore)
            obj("board") {
                int("width", state.board.width)
                int("height", state.board.height)
                bool("wrapH", state.board.topology.wrapHorizontal)
                bool("wrapV", state.board.topology.wrapVertical)
                arr("bonuses") {
                    for ((coord, bonus) in state.board.bonusSquares) {
                        if (bonus != BonusSquareType.NONE) {
                            obj {
                                int("x", coord.x)
                                int("y", coord.y)
                                str("type", bonus.name)
                                str("code", bonus.code)
                            }
                        }
                    }
                }
                arr("tiles") {
                    for ((coord, placed) in state.board.placedTiles.entries.sortedWith(compareBy({ it.value.placedOnTurn }, { it.key.y }, { it.key.x }))) {
                        obj { tileFields(coord, placed) }
                    }
                }
            }
            arr("seats") {
                for (seat in state.seats) {
                    obj {
                        int("seatIndex", seat.seatIndex)
                        str("displayName", seat.displayName)
                        str("kind", seat.kind.name)
                        int("score", state.scores[seat.seatIndex] ?: 0)
                        bool("resigned", seat.seatIndex in state.resignedSeats)
                    }
                }
            }
            arr("turns") {
                for (rec in state.turnHistory.sortedBy { it.turnNumber }) {
                    obj {
                        int("turnNumber", rec.turnNumber)
                        int("seatIndex", rec.seatIndex)
                        str("playerName", namesBySeat[rec.seatIndex] ?: "Player ${rec.seatIndex + 1}")
                        str(
                            "action",
                            when (rec.action) {
                                is TurnAction.PlayWords -> "PLAY"
                                is TurnAction.TileSwap -> "SWAP"
                                is TurnAction.Pass -> "PASS"
                                is TurnAction.Resign -> "RESIGN"
                            }
                        )
                        int("scoreDelta", rec.scoreDelta)
                        arr("words") {
                            for (fw in rec.formedWords) {
                                obj {
                                    str("word", fw.word)
                                    int("score", fw.score)
                                    str("axis", fw.axis.name)
                                }
                            }
                        }
                        if (rec.action is TurnAction.PlayWords) {
                            arr("placements") {
                                for (p in rec.action.placements) {
                                    obj {
                                        int("x", p.coord.x)
                                        int("y", p.coord.y)
                                        int("tileId", p.tileId)
                                        str("blank", p.assignedBlankSymbol ?: "")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            arr("scoreAdjustments") {
                for (adj in state.scoreAdjustments) {
                    obj {
                        int("turnNumber", adj.turnNumber)
                        int("seatIndex", adj.seatIndex)
                        int("delta", adj.delta)
                    }
                }
            }
            arr("shiftHistory") {
                for (sh in state.shiftHistory.sortedBy { it.executedAfterTurnNumber }) {
                    obj {
                        int("afterTurn", sh.executedAfterTurnNumber)
                        str("kind", sh.kind.name)
                        str("axis", sh.axis.name)
                        int("index", sh.index)
                        str("direction", sh.direction.name)
                        int("ringMinX", sh.ringMinX)
                        int("ringMinY", sh.ringMinY)
                        int("ringSize", sh.ringSize)
                    }
                }
            }
        }
    }

    private fun WasmJson.ObjBuilder.tileFields(coord: Coord, placed: PlacedTile) {
        int("x", coord.x)
        int("y", coord.y)
        int("tileId", placed.tile.id)
        str("symbol", placed.tile.effectiveSymbol)
        int("points", placed.tile.points)
        bool("isBlank", placed.tile.isBlank)
        int("placedOnTurn", placed.placedOnTurn)
    }

    /**
     * The board after each turn, one tile list per turn, or "null" when the final board already shows every
     * earlier position. Shifty shifts, swapped-out blanks and bombed tiles all change the board after the fact.
     */
    private fun buildTurnBoardsJson(state: MatchState): String {
        val turns = state.turnHistory.sortedBy { it.turnNumber }
        val boardChangedLater = state.shiftHistory.isNotEmpty() || state.removedTiles.isNotEmpty() ||
            turns.any { (it.action as? TurnAction.PlayWords)?.blankExchanges?.isNotEmpty() == true }
        if (!boardChangedLater) return "null"
        val plays = turns.filter { it.action is TurnAction.PlayWords }
        return WasmJson.arr {
            for (turn in turns) {
                val board = MatchReplay.boardBeforeTurn(
                    finalBoard = state.board,
                    playRecords = plays,
                    turnNumber = turn.turnNumber + 1,
                    shiftHistory = state.shiftHistory,
                    removedTiles = state.removedTiles
                )
                raw(WasmJson.arr { for ((coord, placed) in board.placedTiles) obj { tileFields(coord, placed) } })
            }
        }
    }

    private fun buildReplayHtml(
        state: MatchState,
        modeFamily: String,
        highestWord: String,
        highestWordScore: Int,
        embeddedJson: String,
        turnBoardsJson: String
    ): String {
        val safeTitle = escapeHtml("${state.ruleset.name} — Competitive Words Replay")
        val safeJsonForScript = embeddedJson.replace("<", "\\u003c")
        val safeTurnBoards = turnBoardsJson.replace("<", "\\u003c")
        val bestWordLine = if (highestWord.isNotBlank()) " · Best word: ${escapeHtml(highestWord)} (+$highestWordScore)" else ""
        val scoreLine = state.seats.joinToString(" · ") { seat ->
            "${escapeHtml(seat.displayName)}: ${state.scores[seat.seatIndex] ?: 0}"
        }
        return """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>$safeTitle</title>
<style>
:root{color-scheme:dark;--bg:#121519;--panel:#1c2128;--border:#303742;--text:#edf2f7;--muted:#9aa6b2;--accent:#7dd3fc;--tile:#fff6e2;--tile-text:#1b1610;--last:#ffe08a;}
*{box-sizing:border-box}
body{margin:0;padding:16px;font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;background:var(--bg);color:var(--text);display:flex;justify-content:center}
.wrap{width:100%;max-width:960px;display:flex;flex-direction:column;gap:14px}
.card{background:var(--panel);border:1px solid var(--border);border-radius:14px;padding:14px}
h1{margin:0 0 4px;font-size:1.25rem}
.meta{color:var(--muted);font-size:.9rem}
.grid-layout{display:grid;grid-template-columns:minmax(260px,1fr) 300px;gap:14px;align-items:start}
@media(max-width:780px){.grid-layout{grid-template-columns:1fr}}
.board{display:grid;gap:2px;background:#262d37;padding:4px;border-radius:10px;aspect-ratio:1/1;width:100%}
.cell{position:relative;display:flex;align-items:center;justify-content:center;border-radius:4px;background:#232a34;font-weight:800;font-size:clamp(9px,1.8vw,15px);user-select:none}
.cell.b-DOUBLE_LETTER{background:#24485f;color:#bfe6ff}.cell.b-TRIPLE_LETTER{background:#183a6e;color:#dbeafe}.cell.b-QUADRUPLE_LETTER{background:#3b2a78;color:#ede9fe}.cell.b-DOUBLE_WORD{background:#5d3b2b;color:#ffedd5}.cell.b-TRIPLE_WORD{background:#6d2431;color:#ffe4e6}.cell.b-BLOCKED{background:#111418}
.cell.tile{background:var(--tile);color:var(--tile-text);box-shadow:inset 0 -2px 0 rgba(0,0,0,.22)}
.cell.tile.latest{background:var(--last);outline:2px solid var(--accent)}
.pts{position:absolute;right:2px;bottom:1px;font-size:.55em;font-weight:700;opacity:.8}
.controls{display:flex;flex-wrap:wrap;align-items:center;gap:8px;margin-top:10px}
button{min-height:40px;padding:6px 12px;border-radius:999px;border:1px solid var(--border);background:#252c36;color:var(--text);font-weight:700;cursor:pointer}
button.primary{background:var(--accent);color:#082032;border-color:transparent}
input[type=range]{flex:1;min-width:120px}
.turn-list{list-style:none;margin:0;padding:0;max-height:460px;overflow:auto;display:flex;flex-direction:column;gap:6px}
.turn-item{padding:8px 10px;border-radius:8px;border:1px solid var(--border);background:#171c22;cursor:pointer;font-size:.86rem}
.turn-item.active{border-color:var(--accent);background:#1d2b38}
.scores{display:flex;flex-wrap:wrap;gap:8px;margin-bottom:10px}
.score-pill{padding:6px 10px;border-radius:999px;background:#232a34;border:1px solid var(--border);font-size:.85rem;font-weight:700}
</style>
</head>
<body>
<div class="wrap">
  <div class="card">
    <h1>${escapeHtml(state.ruleset.name)}</h1>
    <div class="meta">$scoreLine$bestWordLine · Mode: ${escapeHtml(modeFamily)} · ${state.turnHistory.size} turns</div>
  </div>
  <div class="grid-layout">
    <div class="card">
      <div id="scores" class="scores"></div>
      <div id="board" class="board"></div>
      <div class="controls">
        <button id="btn-prev" type="button">◀ Prev</button>
        <button id="btn-play" class="primary" type="button">▶ Auto</button>
        <button id="btn-next" type="button">Next ▶</button>
        <input id="scrubber" type="range" min="0" value="0">
        <span id="step-label" class="meta"></span>
      </div>
    </div>
    <div class="card">
      <div class="meta" style="margin-bottom:8px">Turn Log (tap any turn to jump)</div>
      <ol id="turns" class="turn-list"></ol>
    </div>
  </div>
</div>
<script id="replay-data" type="application/json">$safeJsonForScript</script>
<script id="turn-boards" type="application/json">$safeTurnBoards</script>
<script>
(() => {
  const data = JSON.parse(document.getElementById('replay-data').textContent);
  const turns = data.turns || [];
  const bonuses = new Map((data.board.bonuses || []).map(b => [b.x + ',' + b.y, b]));
  const tiles = data.board.tiles || [];
  // Tiles as they stood after each turn, when they moved or left the board later (null otherwise)
  const turnBoards = JSON.parse(document.getElementById('turn-boards').textContent);
  const boardEl = document.getElementById('board');
  const turnsEl = document.getElementById('turns');
  const scoresEl = document.getElementById('scores');
  const scrubber = document.getElementById('scrubber');
  const stepLabel = document.getElementById('step-label');
  const playBtn = document.getElementById('btn-play');
  scrubber.max = String(turns.length);
  boardEl.style.gridTemplateColumns = 'repeat(' + data.board.width + ', minmax(0, 1fr))';
  let step = turns.length;
  let timer = null;

  function render() {
    scrubber.value = String(step);
    const activeTurnNum = step > 0 ? turns[step - 1].turnNumber : 0;
    stepLabel.textContent = step === 0 ? 'Start' : ('Turn ' + activeTurnNum + ' / ' + turns.length);
    const running = new Map((data.seats || []).map(s => [s.seatIndex, 0]));
    for (let i = 0; i < step; i++) {
      running.set(turns[i].seatIndex, (running.get(turns[i].seatIndex) || 0) + (turns[i].scoreDelta || 0));
    }
    // Overtime penalties and failed-challenge bonuses have no turn of their own
    for (const a of (data.scoreAdjustments || [])) {
      if (a.turnNumber <= activeTurnNum) running.set(a.seatIndex, (running.get(a.seatIndex) || 0) + a.delta);
    }
    scoresEl.textContent = '';
    for (const s of (data.seats || [])) {
      const pill = document.createElement('span');
      pill.className = 'score-pill';
      pill.textContent = s.displayName + ': ' + (step === turns.length ? s.score : (running.get(s.seatIndex) || 0));
      scoresEl.appendChild(pill);
    }
    const visibleTiles = new Map();
    const stepTiles = turnBoards && step > 0 ? turnBoards[step - 1] : tiles;
    for (const t of stepTiles) {
      if (t.placedOnTurn <= activeTurnNum) visibleTiles.set(t.x + ',' + t.y, t);
    }
    boardEl.textContent = '';
    for (let y = 0; y < data.board.height; y++) {
      for (let x = 0; x < data.board.width; x++) {
        const key = x + ',' + y;
        const cell = document.createElement('div');
        cell.className = 'cell';
        const tile = visibleTiles.get(key);
        const bonus = bonuses.get(key);
        if (tile) {
          cell.classList.add('tile');
          if (activeTurnNum > 0 && tile.placedOnTurn === activeTurnNum) cell.classList.add('latest');
          cell.textContent = tile.symbol;
          const pts = document.createElement('span');
          pts.className = 'pts';
          pts.textContent = String(tile.points);
          cell.appendChild(pts);
        } else if (bonus) {
          cell.classList.add('b-' + bonus.type);
          cell.textContent = bonus.code || '';
        }
        boardEl.appendChild(cell);
      }
    }
    turnsEl.querySelectorAll('.turn-item').forEach((li, idx) => {
      li.classList.toggle('active', idx + 1 === step);
    });
  }

  turns.forEach((t, idx) => {
    const li = document.createElement('li');
    li.className = 'turn-item';
    const words = (t.words || []).map(w => w.word).join(', ');
    li.textContent = '#' + t.turnNumber + ' ' + t.playerName + ': ' + (words ? words + ' (+' + t.scoreDelta + ')' : t.action);
    li.addEventListener('click', () => { step = idx + 1; render(); });
    turnsEl.appendChild(li);
  });

  document.getElementById('btn-prev').addEventListener('click', () => { step = Math.max(0, step - 1); render(); });
  document.getElementById('btn-next').addEventListener('click', () => { step = Math.min(turns.length, step + 1); render(); });
  scrubber.addEventListener('input', () => { step = Number(scrubber.value) || 0; render(); });
  playBtn.addEventListener('click', () => {
    if (timer) { clearInterval(timer); timer = null; playBtn.textContent = '▶ Auto'; return; }
    if (step >= turns.length) step = 0;
    playBtn.textContent = '⏸ Pause';
    timer = setInterval(() => {
      if (step >= turns.length) { clearInterval(timer); timer = null; playBtn.textContent = '▶ Auto'; return; }
      step += 1;
      render();
    }, 900);
  });
  render();
})();
</script>
</body>
</html>"""
    }

    private fun escapeHtml(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }
}
