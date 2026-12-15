package com.competitivewords.core.util

import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.Board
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
        val words: List<HiddenWord>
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
            words = extractedWords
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

        // Scan horizontal contiguous runs of length >= 2
        for (y in 0 until h) {
            var x = 0
            while (x < w) {
                if (board.placedTiles[Coord(x, y)] == null) {
                    x++
                    continue
                }
                val startX = x
                val coords = ArrayList<Coord>()
                val sb = StringBuilder()
                while (x < w) {
                    val c = Coord(x, y)
                    val placed = board.placedTiles[c] ?: break
                    coords.add(c)
                    sb.append(placed.tile.effectiveSymbol.uppercase())
                    x++
                }
                if (coords.size >= 2) {
                    val fwd = sb.toString()
                    // Reverse tile order, keeping each tile's letters (a CH tile stays "CH").
                    val rev = coords.asReversed().joinToString("") { board.placedTiles.getValue(it).tile.effectiveSymbol.uppercase() }
                    val wordText = if (rev in reverseSpelledWords && fwd !in reverseSpelledWords) rev else fwd
                    results.add(
                        HiddenWord(
                            word = wordText,
                            axis = Axis.HORIZONTAL,
                            start = Coord(startX, y),
                            end = Coord(x - 1, y),
                            coords = coords
                        )
                    )
                }
            }
        }

        // Scan vertical contiguous runs of length >= 2
        for (x in 0 until w) {
            var y = 0
            while (y < h) {
                if (board.placedTiles[Coord(x, y)] == null) {
                    y++
                    continue
                }
                val startY = y
                val coords = ArrayList<Coord>()
                val sb = StringBuilder()
                while (y < h) {
                    val c = Coord(x, y)
                    val placed = board.placedTiles[c] ?: break
                    coords.add(c)
                    sb.append(placed.tile.effectiveSymbol.uppercase())
                    y++
                }
                if (coords.size >= 2) {
                    val fwd = sb.toString()
                    // Reverse tile order, keeping each tile's letters (a CH tile stays "CH").
                    val rev = coords.asReversed().joinToString("") { board.placedTiles.getValue(it).tile.effectiveSymbol.uppercase() }
                    val wordText = if (rev in reverseSpelledWords && fwd !in reverseSpelledWords) rev else fwd
                    results.add(
                        HiddenWord(
                            word = wordText,
                            axis = Axis.VERTICAL,
                            start = Coord(x, startY),
                            end = Coord(x, y - 1),
                            coords = coords
                        )
                    )
                }
            }
        }

        return results.sortedWith(compareBy<HiddenWord> { it.word }.thenBy { it.start.y }.thenBy { it.start.x })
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
function lineBetween(a,b){
  if(a[0]===b[0]){const s=Math.min(a[1],b[1]),e=Math.max(a[1],b[1]),out=[];for(let y=s;y<=e;y++)out.push([a[0],y]);return out;}
  if(a[1]===b[1]){const s=Math.min(a[0],b[0]),e=Math.max(a[0],b[0]),out=[];for(let x=s;x<=e;x++)out.push([x,a[1]]);return out;}
  return [a];
}
function cellAt(ev){const el=document.elementFromPoint(ev.clientX,ev.clientY);return el&&el.classList.contains('cell')?[+el.dataset.x,+el.dataset.y]:null;}
gridEl.addEventListener('pointerdown',ev=>{const p=cellAt(ev);if(!p)return;dragStart=p;dragLine=[p];render();});
window.addEventListener('pointermove',ev=>{if(!dragStart)return;const p=cellAt(ev);if(!p)return;dragLine=lineBetween(dragStart,p);render();});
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
