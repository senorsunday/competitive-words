package com.competitivewords.core.util

import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.Board
import com.competitivewords.core.model.FormedWord
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.TurnRecord
import com.competitivewords.core.tiles.LanguageRegistry
import kotlin.random.Random

/**
 * Converts a completed match's final [Board] into a fully filled-in Word Search puzzle.
 *
 * All letters played during the match remain at their exact grid coordinates, while every
 * empty square on the `width × height` board is filled with frequency-weighted filler letters
 * from the match's language distribution. Extracts every contiguous horizontal and vertical
 * word on the board as the Word Bank and provides plain-text and self-contained interactive
 * printable HTML exports.
 */
object WordSearchExporter {

    data class HiddenWord(
        val word: String,
        val axis: Axis,
        val start: Coord,
        val end: Coord,
        val coords: List<Coord>
    )

    data class WordSearchPuzzle(
        val title: String,
        val width: Int,
        val height: Int,
        val languageCode: String,
        /** Full [height] × [width] matrix of uppercase letter symbols (every cell filled). */
        val grid: List<List<String>>,
        /** Coordinates that belonged to real played tiles from the match (answer key cells). */
        val originalTileCoords: Set<Coord>,
        /** Words present on the board, sorted alphabetically for the Word Bank. */
        val words: List<HiddenWord>,
        /** Rows (and columns) continue across the edge, so hidden words can wrap. */
        val wrapHorizontal: Boolean = false,
        val wrapVertical: Boolean = false
    ) {
        /** Deduplicated alphabetical word bank strings. */
        val wordBank: List<String> get() = words.map { it.word }.distinct().sorted()
    }

    /**
     * Builds a deterministic [WordSearchPuzzle] from [finalBoard].
     * Passing a different [seed] reshuffles only the filler letters while keeping all match words fixed.
     */
    fun buildFromBoard(
        title: String,
        finalBoard: Board,
        playTurnRecords: List<TurnRecord> = emptyList(),
        languageCode: String = "en",
        seed: Long = defaultSeed(title, finalBoard)
    ): WordSearchPuzzle {
        val w = finalBoard.width.coerceAtLeast(1)
        val h = finalBoard.height.coerceAtLeast(1)
        // LanguageRegistry.get resolves aliases such as zh-hans before falling back to English.
        val cleanLang = LanguageRegistry.get(languageCode).code

        // 1. Extract all real horizontal and vertical words currently intact on finalBoard
        val extractedWords = extractBoardWords(finalBoard, playTurnRecords)

        // 2. Prepare frequency-weighted filler alphabet from the match language (no blanks)
        val profile = LanguageRegistry.get(cleanLang)
        val weightedAlphabet = buildList {
            for (spec in profile.distribution.specs) {
                if (!spec.isBlank && spec.symbol.isNotBlank() && spec.count > 0) {
                    val sym = spec.symbol.uppercase()
                    // For single-cell clarity in word searches, use single characters for filler
                    // unless the language exclusively uses multi-char tiles
                    val fillerSym = if (sym.length == 1) sym else sym.first().toString()
                    repeat(spec.count) { add(fillerSym) }
                }
            }
        }.ifEmpty { ('A'..'Z').map { it.toString() } }

        val rng = Random(seed)
        val originalCoords = HashSet<Coord>(finalBoard.placedTiles.size)

        // 3. Build the fully filled width x height matrix
        val grid = List(h) { y ->
            List(w) { x ->
                val c = Coord(x, y)
                val placed = finalBoard.placedTiles[c]
                if (placed != null) {
                    val sym = placed.tile.effectiveSymbol.trim().uppercase().ifEmpty {
                        weightedAlphabet[rng.nextInt(weightedAlphabet.size)]
                    }
                    originalCoords.add(c)
                    sym
                } else {
                    weightedAlphabet[rng.nextInt(weightedAlphabet.size)]
                }
            }
        }

        return WordSearchPuzzle(
            title = title.ifBlank { "Word Search" },
            width = w,
            height = h,
            languageCode = cleanLang,
            grid = grid,
            originalTileCoords = originalCoords,
            words = extractedWords,
            wrapHorizontal = finalBoard.topology.wrapHorizontal,
            wrapVertical = finalBoard.topology.wrapVertical
        )
    }

    fun defaultSeed(title: String, board: Board): Long {
        var hash = -3750763034362895579L
        for (ch in "cw-wordsearch|$title|${board.width}x${board.height}|${board.placedTiles.size}") {
            hash = hash xor ch.code.toLong()
            hash *= 1099511628211L
        }
        return hash
    }

    private fun extractBoardWords(
        board: Board,
        playTurnRecords: List<TurnRecord>
    ): List<HiddenWord> {
        val w = board.width
        val h = board.height
        val results = ArrayList<HiddenWord>()

        // Map played reverse-word spellings if any were explicitly played in reverse
        val reverseSpelledWords = playTurnRecords
            .flatMap { it.formedWords }
            .filter { it.isReversed }
            .map { it.word.uppercase() }
            .toSet()

        // The words as played, by the squares they cover: a run that matches one takes its direction
        // (and, for a full wrapped line, its starting square) from the play, not from its spelling.
        val playedBySquares = HashMap<Pair<Axis, Set<Coord>>, FormedWord>()
        for (rec in playTurnRecords.sortedBy { it.turnNumber }) {
            for (fw in rec.formedWords) {
                if (fw.coords.isNotEmpty()) playedBySquares[fw.axis to fw.coords.toSet()] = fw
            }
        }

        // Scan each row and column for runs of 2+ tiles. On a wrapped axis a run may cross the
        // edge, and a fully occupied wrapped line is one run that visits each square once.
        fun scanLine(line: List<Coord>, wraps: Boolean, axis: Axis) {
            val n = line.size
            val occupied = BooleanArray(n) { board.placedTiles[line[it]] != null }
            val firstEmpty = occupied.indexOfFirst { !it }
            if (firstEmpty < 0 && !wraps) {
                if (n >= 2) addRun(line, axis, results, reverseSpelledWords, board, playedBySquares)
                return
            }
            if (firstEmpty < 0 && n >= 2) {
                // A full wrapped line: read it the way it was played, if a saved loop word covers it.
                val loop = playedBySquares[axis to line.toSet()]?.takeIf { it.isClosedLoop && it.coords.size == n }
                if (loop != null) {
                    val word = loop.coords.joinToString("") { board.placedTiles.getValue(it).tile.effectiveSymbol.uppercase() }
                    results.add(HiddenWord(word = word, axis = axis, start = loop.coords.first(), end = loop.coords.last(), coords = loop.coords))
                    return
                }
            }
            // Start just after an empty square so no run is split at the edge when wrapping.
            val startIdx = if (wraps && firstEmpty >= 0) firstEmpty + 1 else 0
            val order = if (wraps) List(n) { line[(startIdx + it) % n] } else line
            val run = ArrayList<Coord>()
            for (c in order) {
                if (board.placedTiles[c] != null) {
                    run += c
                } else {
                    if (run.size >= 2) addRun(run.toList(), axis, results, reverseSpelledWords, board, playedBySquares)
                    run.clear()
                }
            }
            if (run.size >= 2) addRun(run.toList(), axis, results, reverseSpelledWords, board, playedBySquares)
        }
        for (y in 0 until h) scanLine(List(w) { Coord(it, y) }, board.topology.wrapHorizontal, Axis.HORIZONTAL)
        for (x in 0 until w) scanLine(List(h) { Coord(x, it) }, board.topology.wrapVertical, Axis.VERTICAL)

        return results.sortedWith(compareBy<HiddenWord> { it.word }.thenBy { it.start.y }.thenBy { it.start.x })
    }

    private fun addRun(
        coords: List<Coord>,
        axis: Axis,
        results: MutableList<HiddenWord>,
        reverseSpelledWords: Set<String>,
        board: Board,
        playedBySquares: Map<Pair<Axis, Set<Coord>>, FormedWord> = emptyMap()
    ) {
        val fwd = coords.joinToString("") { board.placedTiles.getValue(it).tile.effectiveSymbol.uppercase() }
        // Reverse tile order, keeping each tile's letters (a CH tile stays "CH").
        val rev = coords.asReversed().joinToString("") { board.placedTiles.getValue(it).tile.effectiveSymbol.uppercase() }
        // The play on these exact squares decides the direction; older records without squares fall
        // back to the spelling.
        val played = playedBySquares[axis to coords.toSet()]
        val reversed = if (played != null) played.isReversed else rev in reverseSpelledWords && fwd !in reverseSpelledWords
        val wordText = if (reversed) rev else fwd
        results.add(HiddenWord(word = wordText, axis = axis, start = coords.first(), end = coords.last(), coords = coords))
    }

    /**
     * Formats the filled-in Word Search as clean monospaced plain text with a word bank
     * suitable for messaging apps, notes, or printing.
     */
    fun formatPlainText(puzzle: WordSearchPuzzle): String = buildString {
        appendLine("${puzzle.title} — Word Search (${puzzle.width}×${puzzle.height})")
        appendLine()
        for (row in puzzle.grid) {
            appendLine(row.joinToString(" "))
        }
        val bank = puzzle.wordBank
        if (bank.isNotEmpty()) {
            appendLine()
            appendLine("WORDS TO FIND (${bank.size}):")
            bank.chunked(4).forEach { chunk ->
                appendLine(chunk.joinToString("  •  "))
            }
        }
    }.trimEnd()

    /**
     * Generates a self-contained, offline interactive & printable HTML5 Word Search puzzle.
     * Recipients can click/drag across letters in any browser to highlight & cross off words,
     * toggle the Answer Key, or click Print for a clean paper worksheet.
     */
    fun exportInteractiveHtml(puzzle: WordSearchPuzzle): String {
        val safeTitle = htmlEscape("${puzzle.title} — Word Search")
        val safeHeading = htmlEscape(puzzle.title)
        val safeSub = htmlEscape("${puzzle.width}×${puzzle.height} Word Search • ${puzzle.wordBank.size} words to find")
        val gridJson = puzzle.grid.joinToString(",", "[", "]") { row ->
            row.joinToString(",", "[", "]") { cell -> "\"${jsonEscape(cell)}\"" }
        }
        val wordsJson = puzzle.words.joinToString(",", "[", "]") { hw ->
            val coordsJson = hw.coords.joinToString(",", "[", "]") { c -> "[${c.x},${c.y}]" }
            """{"w":"${jsonEscape(hw.word)}","c":$coordsJson}"""
        }
        val origJson = puzzle.originalTileCoords.joinToString(",", "[", "]") { c -> "[${c.x},${c.y}]" }

        return """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src 'none'; connect-src 'none'; base-uri 'none'; form-action 'none'; object-src 'none'">
<meta name="referrer" content="no-referrer">
<title>$safeTitle</title>
<style>
:root{--bg:#f6f3ec;--paper:#fffdf8;--ink:#1b1e23;--muted:#5a6069;--line:#d5cfc3;--accent:#0f766e;--found:#bbf7d0;--sel:#fde68a;--ans:#fed7aa;}
*{box-sizing:border-box}
body{margin:0;padding:16px;background:var(--bg);color:var(--ink);font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;display:flex;justify-content:center}
.sheet{width:100%;max-width:780px;background:var(--paper);border:1px solid var(--line);border-radius:16px;padding:18px;box-shadow:0 4px 16px rgba(0,0,0,.06);display:flex;flex-direction:column;gap:14px}
.hdr{display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap;border-bottom:1px solid var(--line);padding-bottom:10px}
.hdr h1{margin:0;font-size:1.25rem}
.sub{font-size:.85rem;color:var(--muted)}
.btns{display:flex;gap:8px;flex-wrap:wrap}
button{background:#fff;color:var(--ink);border:1px solid var(--line);border-radius:10px;padding:8px 12px;font-weight:700;cursor:pointer;font-size:.84rem}
button.primary{background:var(--accent);color:#fff;border-color:var(--accent)}
.grid-wrap{display:flex;justify-content:center;width:100%;overflow:auto}
.grid{display:grid;grid-template-columns:repeat(${puzzle.width},minmax(18px,1fr));width:min(100%,600px);aspect-ratio:${puzzle.width}/${puzzle.height};border:2px solid var(--ink);background:var(--paper);user-select:none;touch-action:none}
.cell{display:flex;align-items:center;justify-content:center;border:1px solid rgba(0,0,0,.09);font-weight:800;font-size:clamp(9px,2.2vw,18px);letter-spacing:.02em;cursor:pointer}
.cell.sel{background:var(--sel)}
.cell.found{background:var(--found);color:#064e3b}
.cell.ans{background:var(--ans);box-shadow:inset 0 0 0 1.5px #ea580c}
.bank-title{font-size:.85rem;font-weight:800;letter-spacing:.05em;text-transform:uppercase;color:var(--muted)}
.bank{display:grid;grid-template-columns:repeat(auto-fill,minmax(110px,1fr));gap:6px 12px;font-weight:700;font-size:.92rem}
.w-item{padding:4px 8px;border-radius:8px;background:var(--bg)}
.w-item.done{text-decoration:line-through;opacity:.5;background:var(--found)}
@media print{body{background:#fff;padding:0}.sheet{border:none;box-shadow:none;max-width:none}.btns{display:none}.cell{border-color:#ccc}}
</style>
</head>
<body>
<div class="sheet">
  <div class="hdr">
    <div>
      <h1>$safeHeading</h1>
      <div class="sub" id="status">$safeSub</div>
    </div>
    <div class="btns">
      <button id="btnAns">Show Answer Key</button>
      <button id="btnPrint" class="primary">Print</button>
    </div>
  </div>
  <div class="grid-wrap"><div class="grid" id="grid"></div></div>
  <div class="bank-title">Words to Find</div>
  <div class="bank" id="bank"></div>
</div>
<script>
const GRID=$gridJson;
const WORDS=$wordsJson;
const ORIG=$origJson;
const W=${puzzle.width},H=${puzzle.height};
const WRAP_H=${puzzle.wrapHorizontal},WRAP_V=${puzzle.wrapVertical};
const gridEl=document.getElementById('grid');
const bankEl=document.getElementById('bank');
const statusEl=document.getElementById('status');
const cells=[];
const foundSet=new Set();
const foundCells=new Set();
let showAns=false,dragStart=null,dragLine=[];
const origSet=new Set(ORIG.map(p=>p[0]+','+p[1]));
const uniqueWords=[...new Set(WORDS.map(x=>x.w))].sort();
for(let y=0;y<H;y++){for(let x=0;x<W;x++){const d=document.createElement('div');d.className='cell';d.textContent=GRID[y][x];d.dataset.x=x;d.dataset.y=y;gridEl.appendChild(d);cells.push(d);}}
function render(){
  const selSet=new Set(dragLine.map(p=>p[0]+','+p[1]));
  for(const d of cells){
    const k=d.dataset.x+','+d.dataset.y;
    d.className='cell'+(foundCells.has(k)?' found':'')+(selSet.has(k)?' sel':'')+(showAns&&origSet.has(k)?' ans':'');
  }
  bankEl.innerHTML='';
  for(const w of uniqueWords){const sp=document.createElement('div');sp.className='w-item'+(foundSet.has(w)?' done':'');sp.textContent=w;bankEl.appendChild(sp);}
  statusEl.textContent=W+'×'+H+' Word Search • '+foundSet.size+' / '+uniqueWords.length+' found';
}
// Squares from a to b along one axis, stepping by dir and wrapping at the edge (n squares).
function walk(a,b,axis,dir,n){
  const out=[a];let cur=a;
  for(let i=0;i<n&&(cur[0]!==b[0]||cur[1]!==b[1]);i++){
    cur=axis==='x'?[(cur[0]+dir+n)%n,cur[1]]:[cur[0],(cur[1]+dir+n)%n];out.push(cur);
  }
  return out;
}
// The direct line, or on a wrapped axis the way round the edge: whichever continues the
// path the pointer is on (else the shorter), so words crossing the edge can be selected.
function lineBetween(a,b,prev){
  let options=[];
  if(a[1]===b[1]){options.push(walk(a,b,'x',b[0]>=a[0]?1:-1,W));if(WRAP_H&&a[0]!==b[0])options.push(walk(a,b,'x',b[0]>a[0]?-1:1,W));}
  else if(a[0]===b[0]){options.push(walk(a,b,'y',b[1]>=a[1]?1:-1,H));if(WRAP_V&&a[1]!==b[1])options.push(walk(a,b,'y',b[1]>a[1]?-1:1,H));}
  else return [a];
  const has=(line,p)=>p&&line.some(q=>q[0]===p[0]&&q[1]===p[1]);
  const cont=options.filter(o=>has(o,prev));
  const pool=cont.length?cont:options;
  return pool.reduce((m,o)=>o.length<m.length?o:m);
}
function cellAt(ev){const el=document.elementFromPoint(ev.clientX,ev.clientY);return el&&el.classList.contains('cell')?[+el.dataset.x,+el.dataset.y]:null;}
gridEl.addEventListener('pointerdown',ev=>{const p=cellAt(ev);if(!p)return;dragStart=p;dragLine=[p];render();});
window.addEventListener('pointermove',ev=>{if(!dragStart)return;const p=cellAt(ev);if(!p)return;const end=dragLine[dragLine.length-1];if(end&&end[0]===p[0]&&end[1]===p[1])return;dragLine=lineBetween(dragStart,p,end);render();});
window.addEventListener('pointerup',()=>{
  if(!dragStart)return;
  const cells=dragLine.map(p=>GRID[p[1]][p[0]]);
  const fwd=cells.join('');
  // Reverse the tiles, not the characters, so multi-letter tiles (e.g. CH) keep their spelling.
  const rev=[...cells].reverse().join('');
  const match=uniqueWords.find(w=>w===fwd||w===rev);
  if(match){foundSet.add(match);dragLine.forEach(p=>foundCells.add(p[0]+','+p[1]));}
  dragStart=null;dragLine=[];render();
});
// A cancelled gesture (scroll, system interruption) must not leave a drag in progress.
window.addEventListener('pointercancel',()=>{dragStart=null;dragLine=[];render();});
document.getElementById('btnAns').onclick=()=>{showAns=!showAns;document.getElementById('btnAns').textContent=showAns?'Hide Answer Key':'Show Answer Key';render();};
document.getElementById('btnPrint').onclick=()=>window.print();
render();
</script>
</body>
</html>"""
    }

    private fun htmlEscape(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    private fun jsonEscape(s: String): String = ScriptSafeJson.escape(s)
}
