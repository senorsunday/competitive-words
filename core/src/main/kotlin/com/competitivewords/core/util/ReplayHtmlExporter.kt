package com.competitivewords.core.util

import com.competitivewords.core.engine.MatchReplay
import com.competitivewords.core.model.BonusSquareType
import com.competitivewords.core.model.TurnAction

/**
 * Generates a self-contained, zero-dependency, offline interactive HTML5 replay viewer
 * so anyone (even without the Android app installed) can open a shared `.html` file in
 * any mobile or desktop browser and step through the game turn-by-turn.
 */
object ReplayHtmlExporter {

    fun exportHtml(
        replay: ReplayCodec.PortableReplay,
        shareCode: String? = null
    ): String {
        val finalBoard = replay.toFinalBoard()
        val seatKeys = (replay.playerNamesBySeat.keys + replay.finalScores.keys).distinct().sorted()
        val frames = MatchReplay.buildFrames(
            finalBoard = finalBoard,
            playRecords = replay.playTurnRecords.filter { it.action is TurnAction.PlayWords },
            seatIndices = seatKeys,
            shiftHistory = replay.shiftHistory,
            // A replay can carry passes, swaps and resignations too; they change scores but get no frame.
            nonPlayRecords = replay.playTurnRecords.filter { it.action !is TurnAction.PlayWords }
        )
        val payloadJson = buildPayloadJson(replay, frames, seatKeys, shareCode)
        val safeTitle = htmlEscape("Competitive Words Replay — ${replay.rulesetName}")
        val safeRuleset = htmlEscape(replay.rulesetName)
        val safeSubtitle = htmlEscape("${replay.boardWidth}×${replay.boardHeight} • ${replay.topology.label} • ${replay.totalTurns} turns")

        return """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src 'none'; connect-src 'none'; base-uri 'none'; form-action 'none'; object-src 'none'">
<meta name="referrer" content="no-referrer">
<title>$safeTitle</title>
<style>
:root{--bg:#f4f1ea;--surface:#ffffff;--surface2:#eae5db;--text:#1c1b18;--muted:#5c584f;--border:#d4cec2;--accent:#1e6b52;--tile:#f7e4b6;--tile-border:#c9a66b;--tile-text:#231b0e;--tile-hi:#ffe082;--tile-hi-ring:#e65100;--b2l:#b3e5fc;--b3l:#29b6f6;--b2w:#ffcdd2;--b3w:#e53935;--bblk:#424242;}
@media (prefers-color-scheme:dark){:root{--bg:#141517;--surface:#1e2024;--surface2:#282b31;--text:#f1f3f4;--muted:#9aa0a6;--border:#3c4043;--accent:#4fd1a5;--tile:#ebd09b;--tile-border:#a37d3e;--tile-text:#1c1408;--tile-hi:#ffd54f;--tile-hi-ring:#ff9100;--b2l:#1e4d6b;--b3l:#0277bd;--b2w:#6e2c35;--b3w:#b71c1c;--bblk:#111;}}
*{box-sizing:border-box}
body{margin:0;padding:14px;background:var(--bg);color:var(--text);font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;display:flex;justify-content:center}
.wrap{width:100%;max-width:720px;display:flex;flex-direction:column;gap:12px}
.card{background:var(--surface);border:1px solid var(--border);border-radius:14px;padding:12px 14px;box-shadow:0 2px 8px rgba(0,0,0,.06)}
.hdr{display:flex;justify-content:space-between;align-items:center;gap:8px;flex-wrap:wrap}
.hdr h1{font-size:1.1rem;margin:0}
.sub{font-size:.82rem;color:var(--muted)}
.scores{display:flex;gap:8px;flex-wrap:wrap}
.score-pill{flex:1 1 120px;background:var(--surface2);border-radius:10px;padding:8px 10px;display:flex;justify-content:space-between;align-items:center;border:2px solid transparent}
.score-pill.lead{border-color:var(--accent)}
.score-pill .name{font-weight:600;font-size:.9rem;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.score-pill .pts{font-weight:800;font-size:1.05rem;font-variant-numeric:tabular-nums}
.board-wrap{width:100%;overflow:auto;display:flex;justify-content:center}
.board{display:grid;gap:2px;background:var(--border);padding:3px;border-radius:8px;width:min(100%,560px);aspect-ratio:1/1}
.cell{position:relative;display:flex;align-items:center;justify-content:center;background:var(--surface2);border-radius:3px;user-select:none;font-weight:700;font-size:clamp(8px,2.2vw,16px);overflow:hidden}
.cell.b-S{background:var(--b2w);color:#4a1016;box-shadow:inset 0 0 0 1.5px rgba(255,255,255,.45)}
.cell.b-2L{background:var(--b2l);color:#0b2d42;font-size:clamp(7px,1.5vw,11px)}
.cell.b-3L{background:var(--b3l);color:#fff;font-size:clamp(7px,1.5vw,11px)}
.cell.b-4L{background:#2D1E8F;color:#fff;font-size:clamp(7px,1.5vw,11px)}
.cell.b-2W{background:var(--b2w);color:#4a1016;font-size:clamp(7px,1.5vw,11px)}
.cell.b-3W{background:var(--b3w);color:#fff;font-size:clamp(7px,1.5vw,11px)}
.cell.b-X{background:var(--bblk)}
.tile{position:absolute;inset:1px;background:var(--tile);border:1px solid var(--tile-border);color:var(--tile-text);border-radius:4px;display:flex;align-items:center;justify-content:center;font-weight:800;box-shadow:0 1px 2px rgba(0,0,0,.22)}
.tile.hi{background:var(--tile-hi);box-shadow:0 0 0 2px var(--tile-hi-ring) inset,0 1px 4px rgba(0,0,0,.35)}
.tile.blank{color:#6a1b9a}
.tile .pt{position:absolute;right:2px;bottom:1px;font-size:.55em;font-weight:700;opacity:.82}
.caption{font-weight:600;font-size:.95rem;min-height:1.4em;text-align:center}
.controls{display:flex;align-items:center;gap:6px;flex-wrap:wrap;justify-content:center}
button{background:var(--surface2);color:var(--text);border:1px solid var(--border);border-radius:9px;padding:8px 12px;font-weight:700;cursor:pointer;font-size:.88rem;min-height:38px}
button.primary{background:var(--accent);color:#fff;border-color:var(--accent)}
button:disabled{opacity:.4;cursor:default}
input[type=range]{width:100%;accent-color:var(--accent)}
.log{max-height:220px;overflow:auto;display:flex;flex-direction:column;gap:4px}
.log-row{display:flex;justify-content:space-between;gap:8px;padding:6px 9px;border-radius:8px;cursor:pointer;font-size:.86rem;background:transparent;border:1px solid transparent;text-align:left;width:100%}
.log-row:hover{background:var(--surface2)}
.log-row.active{background:var(--surface2);border-color:var(--accent);font-weight:700}
.code-box{font-family:monospace;font-size:.74rem;word-break:break-all;background:var(--surface2);padding:8px;border-radius:8px;max-height:64px;overflow:auto}
</style>
</head>
<body>
<div class="wrap">
  <div class="card hdr">
    <div>
      <h1>$safeRuleset</h1>
      <div class="sub">$safeSubtitle</div>
    </div>
    <div class="sub" id="stepCounter">0 / 0</div>
  </div>
  <div class="scores" id="scores"></div>
  <div class="card">
    <div class="board-wrap"><div class="board" id="board"></div></div>
  </div>
  <div class="card" style="display:flex;flex-direction:column;gap:8px">
    <div class="caption" id="caption"></div>
    <input type="range" id="scrubber" min="0" max="0" value="0" aria-label="Replay step">
    <div class="controls">
      <button id="btnStart" title="Start">⏮</button>
      <button id="btnPrev" title="Previous">◀ Prev</button>
      <button id="btnPlay" class="primary">▶ Play</button>
      <button id="btnNext" title="Next">Next ▶</button>
      <button id="btnEnd" title="End">⏭</button>
      <button id="btnSpeed">1×</button>
    </div>
  </div>
  <div class="card">
    <div class="sub" style="margin-bottom:6px;font-weight:700">Turn Log (click any move to jump)</div>
    <div class="log" id="turnLog"></div>
  </div>
  <div class="card" id="codeCard" style="display:none">
    <div class="sub" style="margin-bottom:4px;font-weight:700">Competitive Words In-App Replay Code</div>
    <div class="code-box" id="shareCode"></div>
  </div>
</div>
<script>
const DATA = $payloadJson;
let step = 0;
let playing = false;
let timer = null;
const speeds = [1400, 950, 500];
const speedLabels = ["0.75×", "1×", "2×"];
let speedIdx = 1;

const boardEl = document.getElementById("board");
const scoresEl = document.getElementById("scores");
const captionEl = document.getElementById("caption");
const stepCounterEl = document.getElementById("stepCounter");
const scrubberEl = document.getElementById("scrubber");
const logEl = document.getElementById("turnLog");
const btnPlay = document.getElementById("btnPlay");
const btnSpeed = document.getElementById("btnSpeed");

boardEl.style.gridTemplateColumns = "repeat(" + DATA.w + ", 1fr)";
boardEl.style.gridTemplateRows = "repeat(" + DATA.h + ", 1fr)";
scrubberEl.max = Math.max(0, DATA.frames.length - 1);

if (DATA.code) {
  document.getElementById("codeCard").style.display = "block";
  document.getElementById("shareCode").textContent = DATA.code;
}

const bonusMap = new Map();
for (const b of DATA.bonuses) bonusMap.set(b[0] + "," + b[1], b[2]);
const startSet = new Set(DATA.starts.map(s => s[0] + "," + s[1]));

function render() {
  const f = DATA.frames[step] || DATA.frames[0];
  stepCounterEl.textContent = "Step " + step + " / " + (DATA.frames.length - 1);
  scrubberEl.value = step;
  captionEl.textContent = f.caption;

  const maxScore = Math.max(...DATA.seats.map(s => f.scores[s.id] || 0), 0);
  scoresEl.innerHTML = "";
  for (const s of DATA.seats) {
    const val = f.scores[s.id] || 0;
    const pill = document.createElement("div");
    pill.className = "score-pill" + (val === maxScore && maxScore > 0 ? " lead" : "");
    const n = document.createElement("span"); n.className = "name"; n.textContent = s.name;
    const p = document.createElement("span"); p.className = "pts"; p.textContent = String(val);
    pill.appendChild(n); pill.appendChild(p);
    scoresEl.appendChild(pill);
  }

  const tileMap = new Map();
  if (Array.isArray(f.tiles)) {
    for (const t of f.tiles) {
      tileMap.set(t.x + "," + t.y, t);
    }
  } else {
    for (const t of DATA.tiles) {
      if (t.turn <= f.turn) tileMap.set(t.x + "," + t.y, t);
    }
  }

  boardEl.innerHTML = "";
  for (let y = 0; y < DATA.h; y++) {
    for (let x = 0; x < DATA.w; x++) {
      const k = x + "," + y;
      const cell = document.createElement("div");
      const bonus = bonusMap.get(k) || "";
      const isStart = startSet.has(k);
      cell.className = "cell" + (bonus ? " b-" + bonus : "") + (isStart && bonus !== "X" ? " b-S" : "");
      if (!tileMap.has(k)) {
        cell.textContent = (bonus && bonus !== "X")
          ? (isStart ? "◎ " + bonus : bonus)
          : (isStart ? "◎" : "");
      } else {
        const t = tileMap.get(k);
        const tile = document.createElement("div");
        tile.className = "tile" + (t.turn === f.hiTurn ? " hi" : "") + (t.blank ? " blank" : "");
        tile.textContent = t.sym;
        const pt = document.createElement("span");
        pt.className = "pt";
        pt.textContent = String(t.pts);
        tile.appendChild(pt);
        cell.appendChild(tile);
      }
      boardEl.appendChild(cell);
    }
  }

  document.getElementById("btnStart").disabled = step === 0;
  document.getElementById("btnPrev").disabled = step === 0;
  document.getElementById("btnNext").disabled = step >= DATA.frames.length - 1;
  document.getElementById("btnEnd").disabled = step >= DATA.frames.length - 1;
  btnPlay.textContent = playing ? "⏸ Pause" : "▶ Play";

  for (const row of logEl.children) {
    row.classList.toggle("active", Number(row.dataset.step) === step);
  }
}

function buildLog() {
  logEl.innerHTML = "";
  DATA.frames.forEach((f, idx) => {
    const btn = document.createElement("button");
    btn.className = "log-row";
    btn.dataset.step = String(idx);
    const left = document.createElement("span"); left.textContent = f.caption;
    const right = document.createElement("span"); right.textContent = f.delta ? ("+" + f.delta) : "";
    btn.appendChild(left); btn.appendChild(right);
    btn.addEventListener("click", () => { stopPlay(); step = idx; render(); });
    logEl.appendChild(btn);
  });
}

function stopPlay() {
  playing = false;
  if (timer) { clearInterval(timer); timer = null; }
}

function togglePlay() {
  if (playing) { stopPlay(); render(); return; }
  if (step >= DATA.frames.length - 1) step = 0;
  playing = true;
  render();
  timer = setInterval(() => {
    if (step >= DATA.frames.length - 1) { stopPlay(); render(); return; }
    step++;
    render();
  }, speeds[speedIdx]);
}

document.getElementById("btnStart").onclick = () => { stopPlay(); step = 0; render(); };
document.getElementById("btnPrev").onclick = () => { stopPlay(); step = Math.max(0, step - 1); render(); };
document.getElementById("btnNext").onclick = () => { stopPlay(); step = Math.min(DATA.frames.length - 1, step + 1); render(); };
document.getElementById("btnEnd").onclick = () => { stopPlay(); step = DATA.frames.length - 1; render(); };
btnPlay.onclick = togglePlay;
btnSpeed.onclick = () => {
  speedIdx = (speedIdx + 1) % speeds.length;
  btnSpeed.textContent = speedLabels[speedIdx];
  if (playing) { stopPlay(); togglePlay(); }
};
scrubberEl.oninput = (e) => { stopPlay(); step = Number(e.target.value); render(); };
document.addEventListener("keydown", (e) => {
  // Let focused buttons and the scrubber handle their own keys (Space activates a button).
  const tag = e.target && e.target.tagName;
  if (tag === "BUTTON" || tag === "INPUT" || tag === "SELECT" || tag === "TEXTAREA") return;
  if (e.key === "ArrowLeft") { stopPlay(); step = Math.max(0, step - 1); render(); }
  else if (e.key === "ArrowRight") { stopPlay(); step = Math.min(DATA.frames.length - 1, step + 1); render(); }
  else if (e.key === " ") { e.preventDefault(); togglePlay(); }
});

buildLog();
render();
</script>
</body>
</html>
"""
    }

    private fun buildPayloadJson(
        replay: ReplayCodec.PortableReplay,
        frames: List<MatchReplay.ReplayFrame>,
        seatKeys: List<Int>,
        shareCode: String?
    ): String {
        val sb = StringBuilder(4096)
        sb.append("{")
        sb.append("\"w\":").append(replay.boardWidth).append(",")
        sb.append("\"h\":").append(replay.boardHeight).append(",")
        sb.append("\"code\":").append(if (shareCode.isNullOrBlank()) "null" else jsonString(shareCode)).append(",")

        // Seats
        sb.append("\"seats\":[")
        sb.append(
            seatKeys.joinToString(",") { seat ->
                "{\"id\":$seat,\"name\":${jsonString(replay.playerNamesBySeat[seat] ?: "Player ${seat + 1}")}}"
            }
        )
        sb.append("],")

        // Start squares
        val starts = replay.toFinalBoard().startZone.squares()
        sb.append("\"starts\":[")
        sb.append(starts.joinToString(",") { "[${it.x},${it.y}]" })
        sb.append("],")

        // Bonuses
        sb.append("\"bonuses\":[")
        sb.append(
            replay.bonusSquares.entries
                .filter { it.value != BonusSquareType.NONE }
                .joinToString(",") { (c, b) ->
                    val code = when (b) {
                        BonusSquareType.DOUBLE_LETTER -> "2L"
                        BonusSquareType.TRIPLE_LETTER -> "3L"
                        BonusSquareType.QUADRUPLE_LETTER -> "4L"
                        BonusSquareType.DOUBLE_WORD -> "2W"
                        BonusSquareType.TRIPLE_WORD -> "3W"
                        BonusSquareType.BLOCKED -> "X"
                        BonusSquareType.NONE -> ""
                    }
                    "[${c.x},${c.y},${jsonString(code)}]"
                }
        )
        sb.append("],")

        // Tiles
        sb.append("\"tiles\":[")
        sb.append(
            replay.placedTiles.joinToString(",") { pt ->
                val sym = pt.tile.effectiveSymbol
                "{\"x\":${pt.coord.x},\"y\":${pt.coord.y},\"sym\":${jsonString(sym)},\"pts\":${pt.tile.points},\"blank\":${pt.tile.isBlank},\"turn\":${pt.placedOnTurn}}"
            }
        )
        sb.append("],")

        // Frames
        val includePerFrameTiles = replay.shiftHistory.isNotEmpty() ||
            replay.playTurnRecords.any { (it.action as? TurnAction.PlayWords)?.blankExchanges?.isNotEmpty() == true }
        sb.append("\"frames\":[")
        sb.append(
            frames.withIndex().joinToString(",") { (frameIndex, frame) ->
                val rec = frame.activeRecord
                val caption = if (rec == null) {
                    "Start of game (${replay.boardWidth}×${replay.boardHeight})"
                } else {
                    val actor = replay.playerNamesBySeat[rec.seatIndex] ?: "Player ${rec.seatIndex + 1}"
                    when (val a = rec.action) {
                        is TurnAction.PlayWords -> {
                            val words = rec.formedWords.joinToString(" + ") { it.displayLabel() }
                            "#${rec.turnNumber} $actor: $words (+${rec.scoreDelta})"
                        }
                        is TurnAction.TileSwap -> "#${rec.turnNumber} $actor swapped ${a.tileIds.size} tiles"
                        is TurnAction.Pass -> "#${rec.turnNumber} $actor passed"
                        is TurnAction.Resign -> "#${rec.turnNumber} $actor resigned"
                    }
                }
                val isFinalFrame = frameIndex == frames.lastIndex && frames.size > 1
                val frameScores = if (isFinalFrame && replay.finalScores.isNotEmpty()) replay.finalScores else frame.scoresBySeat
                val scoresJson = frameScores.entries.joinToString(",") { (k, v) -> "\"$k\":$v" }
                val hi = frame.highlightedTurnNumber ?: -1
                val delta = rec?.scoreDelta ?: 0
                val frameTilesField = if (includePerFrameTiles) {
                    val tilesJson = frame.board.placedTiles.values.joinToString(",") { pt ->
                        val sym = pt.tile.effectiveSymbol
                        "{\"x\":${pt.coord.x},\"y\":${pt.coord.y},\"sym\":${jsonString(sym)},\"pts\":${pt.tile.points},\"blank\":${pt.tile.isBlank},\"turn\":${pt.placedOnTurn}}"
                    }
                    ",\"tiles\":[$tilesJson]"
                } else {
                    ""
                }
                "{\"turn\":${frame.turnNumber},\"hiTurn\":$hi,\"delta\":$delta,\"caption\":${jsonString(caption)},\"scores\":{$scoresJson}$frameTilesField}"
            }
        )
        sb.append("]}")
        return sb.toString()
    }

    private fun htmlEscape(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                '\u2028', '\u2029' -> append(' ')
                else -> if (!ch.isISOControl()) append(ch)
            }
        }
    }

    private fun jsonString(s: String): String = ScriptSafeJson.quote(s)
}
