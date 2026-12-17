package com.competitivewords.core.util

import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.Board
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.TurnRecord
import com.competitivewords.core.tiles.LanguageRegistry
import kotlin.random.Random

/**
 * Converts a completed match's final [Board] into a classic numbered Crossword puzzle
 * with automatically generated hints/clues (and optional user-customized clues).
 *
 * Features:
 * - Tight bounding-box crop around played tiles so empty borders become clean newspaper proportions
 * - Standard top-to-bottom, left-to-right Across & Down clue numbering
 * - Multiple hint styles (Smart Clues with match & structure hints, Anagram Scramble, First-Letter Pattern, Length Only)
 * - Clean monospaced plain-text export and self-contained offline interactive/printable HTML5 crossword solver
 */
object CrosswordExporter {

    enum class HintStyle {
        SMART_CLUES,
        ANAGRAM,
        FIRST_LETTER,
        LENGTH_ONLY
    }

    data class CrosswordEntry(
        val number: Int,
        val axis: Axis,
        val word: String,
        val start: Coord,
        val coords: List<Coord>,
        val smartHint: String,
        val anagramHint: String,
        val firstLetterHint: String,
        val lengthOnlyHint: String,
        val playedBy: String? = null,
        val turnNumber: Int? = null,
        val pointsScored: Int? = null,
        /** Solved right to left (Across) or bottom to top (Down); [coords] are in solving order. */
        val reversed: Boolean = false
    ) {
        val key: String get() = entryId()

        /** Arrow shown before a reversed clue: the direction the answer is written. */
        val directionMarker: String
            get() = when {
                !reversed -> ""
                axis == Axis.HORIZONTAL -> "← "
                else -> "↑ "
            }

        fun hintFor(style: HintStyle, customOverrides: Map<String, String> = emptyMap()): String {
            val custom = customOverrides[entryId()]?.trim()
            if (!custom.isNullOrEmpty()) return custom
            return when (style) {
                HintStyle.SMART_CLUES -> smartHint
                HintStyle.ANAGRAM -> anagramHint
                HintStyle.FIRST_LETTER -> firstLetterHint
                HintStyle.LENGTH_ONLY -> lengthOnlyHint
            }
        }

        fun entryId(): String = "${number}_${if (axis == Axis.HORIZONTAL) "A" else "D"}"
    }

    data class CrosswordPuzzle(
        val title: String,
        val width: Int,
        val height: Int,
        val languageCode: String,
        /** Map from cropped grid coord (0..width-1, 0..height-1) to uppercase letter symbol. Absent = black block. */
        val cellLetters: Map<Coord, String>,
        /** Map from cropped grid coord to clue number (1, 2, 3...) for cells starting an Across or Down word. */
        val cellNumbers: Map<Coord, Int>,
        val acrossEntries: List<CrosswordEntry>,
        val downEntries: List<CrosswordEntry>
    ) {
        val allEntries: List<CrosswordEntry> get() = acrossEntries + downEntries
        val totalWords: Int get() = acrossEntries.size + downEntries.size

        /**
         * Returns a copy of this puzzle with [smartHint] updated from resolved dictionary clues
         * (keyed by uppercase word). Preserves any user-customized hints applied later.
         */
        fun withResolvedClues(cluesByWord: Map<String, String>): CrosswordPuzzle {
            if (cluesByWord.isEmpty()) return this
            val normalized = cluesByWord.entries.associate { (k, v) -> k.uppercase() to v }
            return copy(
                acrossEntries = acrossEntries.map { e ->
                    val resolved = normalized[e.word.uppercase()]
                    if (!resolved.isNullOrBlank()) e.copy(smartHint = resolved) else e
                },
                downEntries = downEntries.map { e ->
                    val resolved = normalized[e.word.uppercase()]
                    if (!resolved.isNullOrBlank()) e.copy(smartHint = resolved) else e
                }
            )
        }
    }

    private data class WordPlayMeta(
        val playerName: String?,
        val turnNumber: Int,
        val score: Int
    )

    private val VOWEL_CHARS = setOf(
        'A', 'E', 'I', 'O', 'U', 'Y',
        'Á', 'É', 'Í', 'Ó', 'Ú', 'Ü', 'À', 'È', 'Ì', 'Ò', 'Ù', 'Â', 'Ê', 'Î', 'Ô', 'Û', 'Ä', 'Ö', 'Å', 'Æ', 'Ø',
        'А', 'Е', 'Ё', 'И', 'О', 'У', 'Ы', 'Э', 'Ю', 'Я', 'Є', 'І', 'Ї',
        'Α', 'Ε', 'Η', 'Ι', 'Ο', 'Υ', 'Ω'
    )

    private val HIGH_VALUE_HINTS = setOf('Q', 'Z', 'X', 'J', 'K', 'V', 'W', 'Y', 'F', 'H')

    fun buildFromBoard(
        title: String,
        finalBoard: Board,
        playTurnRecords: List<TurnRecord> = emptyList(),
        playerNamesBySeat: Map<Int, String> = emptyMap(),
        languageCode: String = "en",
        cropToUsedBounds: Boolean = true
    ): CrosswordPuzzle {
        val cleanLang = if (languageCode in LanguageRegistry.ALL_LANGUAGES) languageCode else "en"
        val placed = finalBoard.placedTiles
        if (placed.isEmpty()) {
            return CrosswordPuzzle(
                title = title.ifBlank { "Crossword" },
                width = finalBoard.width,
                height = finalBoard.height,
                languageCode = cleanLang,
                cellLetters = emptyMap(),
                cellNumbers = emptyMap(),
                acrossEntries = emptyList(),
                downEntries = emptyList()
            )
        }

        val minX: Int
        val maxX: Int
        val minY: Int
        val maxY: Int
        if (cropToUsedBounds) {
            minX = placed.keys.minOf { it.x }
            maxX = placed.keys.maxOf { it.x }
            minY = placed.keys.minOf { it.y }
            maxY = placed.keys.maxOf { it.y }
        } else {
            minX = 0
            maxX = finalBoard.width - 1
            minY = 0
            maxY = finalBoard.height - 1
        }
        val croppedW = (maxX - minX + 1).coerceAtLeast(1)
        val croppedH = (maxY - minY + 1).coerceAtLeast(1)

        val cellLetters = LinkedHashMap<Coord, String>(placed.size)
        for ((coord, tile) in placed) {
            val sym = tile.tile.effectiveSymbol.trim().uppercase()
            if (sym.isNotEmpty()) {
                cellLetters[Coord(coord.x - minX, coord.y - minY)] = sym
            }
        }

        // Index turn metadata for words played during the match
        val wordMeta = HashMap<String, WordPlayMeta>()
        val reverseWords = HashSet<String>()
        // Direction of each play by the squares it covered, in the cropped grid's coordinates.
        val reversedBySquares = HashMap<Pair<Axis, Set<Coord>>, Boolean>()
        for (rec in playTurnRecords.sortedBy { it.turnNumber }) {
            val pName = playerNamesBySeat[rec.seatIndex]
            for (fw in rec.formedWords) {
                val upper = fw.word.uppercase()
                if (fw.isReversed) reverseWords.add(upper)
                if (fw.coords.isNotEmpty()) {
                    reversedBySquares[fw.axis to fw.coords.mapTo(HashSet()) { Coord(it.x - minX, it.y - minY) }] = fw.isReversed
                }
                wordMeta.putIfAbsent(upper, WordPlayMeta(pName, rec.turnNumber, fw.score))
            }
        }

        // Collect every across and down run. A run recorded as a reversed play is solved from its
        // far end, so its coordinates (and its numbered start square) follow the reading order.
        data class Run(val axis: Axis, val coords: List<Coord>, val word: String, val reversed: Boolean, val meta: WordPlayMeta?)
        val runs = ArrayList<Run>()
        fun collectRun(axis: Axis, from: Coord) {
            val forwardCoords = ArrayList<Coord>()
            val sb = StringBuilder()
            var cur = from
            while (cur.x < croppedW && cur.y < croppedH) {
                val sym = cellLetters[cur] ?: break
                forwardCoords.add(cur)
                sb.append(sym)
                cur = if (axis == Axis.HORIZONTAL) Coord(cur.x + 1, cur.y) else Coord(cur.x, cur.y + 1)
            }
            val fwd = sb.toString()
            // Symbols can span several characters (e.g. CH), so reverse by square, not by character.
            val rev = forwardCoords.asReversed().joinToString("") { cellLetters.getValue(it) }
            // The play on these exact squares decides; records without squares fall back to spelling.
            val reversed = reversedBySquares[axis to forwardCoords.toSet()]
                ?: (rev in reverseWords && fwd !in reverseWords)
            val word = if (reversed) rev else fwd
            runs += Run(
                axis = axis,
                coords = if (reversed) forwardCoords.asReversed().toList() else forwardCoords,
                word = word,
                reversed = reversed,
                meta = wordMeta[word] ?: wordMeta[fwd]
            )
        }
        for (y in 0 until croppedH) {
            for (x in 0 until croppedW) {
                val c = Coord(x, y)
                if (c !in cellLetters) continue
                if (Coord(x - 1, y) !in cellLetters && Coord(x + 1, y) in cellLetters) collectRun(Axis.HORIZONTAL, c)
                if (Coord(x, y - 1) !in cellLetters && Coord(x, y + 1) in cellLetters) collectRun(Axis.VERTICAL, c)
            }
        }

        // Standard numbering: each solving start square, row by row, left to right.
        val cellNumbers = LinkedHashMap<Coord, Int>()
        runs.map { it.coords.first() }
            .distinct()
            .sortedWith(compareBy<Coord> { it.y }.thenBy { it.x })
            .forEachIndexed { idx, c -> cellNumbers[c] = idx + 1 }

        fun toEntry(run: Run): CrosswordEntry {
            val num = cellNumbers.getValue(run.coords.first())
            return buildEntry(
                number = num,
                axis = run.axis,
                word = run.word,
                start = run.coords.first(),
                coords = run.coords,
                meta = run.meta,
                languageCode = cleanLang,
                seed = hashSeed(title, num, if (run.axis == Axis.HORIZONTAL) 0 else 1, run.word)
            ).copy(reversed = run.reversed)
        }
        val acrossEntries = runs.filter { it.axis == Axis.HORIZONTAL }.map(::toEntry).sortedBy { it.number }
        val downEntries = runs.filter { it.axis == Axis.VERTICAL }.map(::toEntry).sortedBy { it.number }

        return CrosswordPuzzle(
            title = title.ifBlank { "Crossword" },
            width = croppedW,
            height = croppedH,
            languageCode = cleanLang,
            cellLetters = cellLetters,
            cellNumbers = cellNumbers,
            acrossEntries = acrossEntries,
            downEntries = downEntries
        )
    }

    private fun buildEntry(
        number: Int,
        axis: Axis,
        word: String,
        start: Coord,
        coords: List<Coord>,
        meta: WordPlayMeta?,
        languageCode: String,
        seed: Long
    ): CrosswordEntry {
        val len = word.length

        // 1. First-letter pattern hint: e.g. "S _ _ _ E (5)" or "Q _ (2)"
        val maskedPattern = buildString {
            word.forEachIndexed { idx, ch ->
                if (idx > 0) append(' ')
                when {
                    idx == 0 -> append(ch)
                    len >= 5 && idx == len - 1 -> append(ch)
                    else -> append('_')
                }
            }
        }
        val firstLetterHint = "$maskedPattern ($len)"

        // 2. Scrambled anagram hint
        val scrambled = scrambleDeterministic(word, seed)
        val anagramHint = if (scrambled != word) {
            "Anagram: ${scrambled.toCharArray().joinToString("-")} ($len)"
        } else {
            "Letters: ${word.toCharArray().joinToString("-")} ($len)"
        }

        // 3. Genuine automatic crossword clue (curated lexicon + morphology + wordplay fallback;
        //    never uses match/turn history as a clue).
        val smartHint = CrosswordClueGenerator.generateOfflineClue(
            word = word,
            languageCode = languageCode,
            scrambledFallback = scrambled
        )

        // 4. Length-only hint
        val lengthOnlyHint = "$len letters"

        return CrosswordEntry(
            number = number,
            axis = axis,
            word = word,
            start = start,
            coords = coords,
            smartHint = smartHint,
            anagramHint = anagramHint,
            firstLetterHint = firstLetterHint,
            lengthOnlyHint = lengthOnlyHint,
            playedBy = meta?.playerName,
            turnNumber = meta?.turnNumber,
            pointsScored = meta?.score
        )
    }

    internal fun scrambleDeterministic(word: String, seed: Long): String {
        if (word.length <= 1) return word
        if (word.toSet().size <= 1) return word
        val rng = Random(seed)
        val chars = word.toMutableList()
        repeat(6) {
            chars.shuffle(rng)
            val candidate = chars.joinToString("")
            if (candidate != word) return candidate
        }
        // Guaranteed rotation fallback when shuffle hits identity
        return word.drop(1) + word.first()
    }

    private fun hashSeed(title: String, number: Int, axisOrdinal: Int, word: String): Long {
        var h = -3750763034362895579L
        for (ch in "cw-xword|$title|$number|$axisOrdinal|$word") {
            h = h xor ch.code.toLong()
            h *= 1099511628211L
        }
        return h
    }

    fun formatPlainText(
        puzzle: CrosswordPuzzle,
        hintStyle: HintStyle = HintStyle.SMART_CLUES,
        customHints: Map<String, String> = emptyMap(),
        includeAnswerKey: Boolean = false
    ): String = buildString {
        appendLine("${puzzle.title} — Crossword (${puzzle.width}×${puzzle.height})")
        appendLine()
        // Fixed-width cells: blank cells show their clue number so each clue maps to its run, and the
        // answer key shows whole tile symbols (e.g. "CH") rather than only their first letter.
        val cellWidth = maxOf(
            1,
            puzzle.cellNumbers.values.maxOfOrNull { it.toString().length } ?: 1,
            if (includeAnswerKey) puzzle.cellLetters.values.maxOfOrNull { it.length } ?: 1 else 1
        )
        for (y in 0 until puzzle.height) {
            val rowText = (0 until puzzle.width).joinToString(" ") { x ->
                val c = Coord(x, y)
                val letter = puzzle.cellLetters[c]
                val cell = if (letter == null) {
                    "■"
                } else if (includeAnswerKey) {
                    letter
                } else {
                    puzzle.cellNumbers[c]?.toString() ?: "_"
                }
                cell.padEnd(cellWidth)
            }
            appendLine(rowText.trimEnd())
        }
        if (puzzle.acrossEntries.isNotEmpty()) {
            appendLine()
            appendLine("ACROSS:")
            for (e in puzzle.acrossEntries) {
                val ansSuffix = if (includeAnswerKey) " [${e.word}]" else ""
                appendLine("  ${e.number}. ${e.directionMarker}${e.hintFor(hintStyle, customHints)}$ansSuffix")
            }
        }
        if (puzzle.downEntries.isNotEmpty()) {
            appendLine()
            appendLine("DOWN:")
            for (e in puzzle.downEntries) {
                val ansSuffix = if (includeAnswerKey) " [${e.word}]" else ""
                appendLine("  ${e.number}. ${e.directionMarker}${e.hintFor(hintStyle, customHints)}$ansSuffix")
            }
        }
        if (puzzle.allEntries.any { it.reversed }) {
            appendLine()
            appendLine("← and ↑ mark answers written right to left or bottom to top, starting at their number.")
        }
    }.trimEnd()

    /**
     * Generates a self-contained, offline interactive & printable HTML5 Crossword puzzle.
     * Players can click cells and type answers directly, toggle Across/Down, click clues to focus,
     * check answers, reveal a letter hint, toggle the full Answer Key, or print a clean worksheet.
     */
    fun exportInteractiveHtml(
        puzzle: CrosswordPuzzle,
        hintStyle: HintStyle = HintStyle.SMART_CLUES,
        customHints: Map<String, String> = emptyMap()
    ): String {
        val safeTitle = htmlEscape("${puzzle.title} — Crossword")
        val safeHeading = htmlEscape(puzzle.title)
        val safeSub = htmlEscape(
            "${puzzle.width}×${puzzle.height} Crossword • ${puzzle.acrossEntries.size} Across, ${puzzle.downEntries.size} Down"
        )

        val cellsJson = buildString {
            append("[")
            var first = true
            for (y in 0 until puzzle.height) {
                for (x in 0 until puzzle.width) {
                    val c = Coord(x, y)
                    val sym = puzzle.cellLetters[c] ?: continue
                    val num = puzzle.cellNumbers[c] ?: 0
                    if (!first) append(",")
                    first = false
                    append("""{"x":$x,"y":$y,"a":"${jsonEscape(sym)}","n":$num}""")
                }
            }
            append("]")
        }

        fun entriesToJson(list: List<CrosswordEntry>): String = list.joinToString(",", "[", "]") { e ->
            val coordsJson = e.coords.joinToString(",", "[", "]") { c -> "[${c.x},${c.y}]" }
            val clue = jsonEscape(e.directionMarker + e.hintFor(hintStyle, customHints))
            """{"n":${e.number},"w":"${jsonEscape(e.word)}","h":"$clue","c":$coordsJson}"""
        }

        val reversedNote = if (puzzle.allEntries.any { it.reversed }) {
            " ← and ↑ clues are written right to left or bottom to top, starting at their number."
        } else ""
        val acrossJson = entriesToJson(puzzle.acrossEntries)
        val downJson = entriesToJson(puzzle.downEntries)

        return """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src 'none'; connect-src 'none'; base-uri 'none'; form-action 'none'; object-src 'none'">
<meta name="referrer" content="no-referrer">
<title>$safeTitle</title>
<style>
:root{--bg:#f5f2eb;--paper:#fffdf9;--ink:#171a1f;--muted:#5a6069;--line:#d5cfc3;--accent:#1d4ed8;--hl:#dbeafe;--focus:#fde68a;--ok:#bbf7d0;--bad:#fecaca;}
*{box-sizing:border-box}
body{margin:0;padding:16px;background:var(--bg);color:var(--ink);font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;display:flex;justify-content:center}
.sheet{width:100%;max-width:980px;background:var(--paper);border:1px solid var(--line);border-radius:16px;padding:18px;box-shadow:0 4px 16px rgba(0,0,0,.06);display:flex;flex-direction:column;gap:14px}
.hdr{display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap;border-bottom:1px solid var(--line);padding-bottom:10px}
.hdr h1{margin:0;font-size:1.25rem}
.sub{font-size:.85rem;color:var(--muted)}
.btns{display:flex;gap:8px;flex-wrap:wrap}
button{background:#fff;color:var(--ink);border:1px solid var(--line);border-radius:10px;padding:8px 12px;font-weight:700;cursor:pointer;font-size:.82rem}
button.primary{background:var(--accent);color:#fff;border-color:var(--accent)}
.active-bar{background:#eff6ff;border:1px solid #bfdbfe;border-radius:10px;padding:8px 12px;font-size:.9rem;font-weight:600;min-height:38px}
.layout{display:grid;grid-template-columns:minmax(260px,540px) 1fr;gap:18px;align-items:start}
@media(max-width:780px){.layout{grid-template-columns:1fr}}
.grid{display:grid;grid-template-columns:repeat(${puzzle.width},minmax(18px,1fr));width:100%;aspect-ratio:${puzzle.width}/${puzzle.height};border:2px solid var(--ink);background:var(--ink);gap:1px}
.blk{background:var(--ink)}
.cell{position:relative;background:#fff;display:flex;align-items:center;justify-content:center;cursor:pointer}
.cell.hl{background:var(--hl)}
.cell.focus{background:var(--focus)}
.cell.ok{background:var(--ok)}
.cell.bad{background:var(--bad)}
.num{position:absolute;top:1px;left:2px;font-size:clamp(7px,1.2vw,10px);font-weight:800;color:#334155;pointer-events:none;line-height:1}
.inp{width:100%;height:100%;border:none;background:transparent;text-align:center;font-weight:800;font-size:clamp(10px,2.2vw,19px);text-transform:uppercase;color:var(--ink);outline:none;padding:4px 0 0 0;caret-color:transparent;cursor:pointer}
.clues{display:grid;grid-template-columns:1fr 1fr;gap:14px}
@media(max-width:560px){.clues{grid-template-columns:1fr}}
.clue-col h2{margin:0 0 8px 0;font-size:.85rem;letter-spacing:.06em;text-transform:uppercase;color:var(--accent);border-bottom:1px solid var(--line);padding-bottom:4px}
.clue-list{display:flex;flex-direction:column;gap:4px;max-height:460px;overflow:auto}
.clue{padding:6px 8px;border-radius:8px;font-size:.86rem;cursor:pointer;line-height:1.3}
.clue:hover{background:var(--bg)}
.clue.sel{background:var(--hl);font-weight:700}
@media print{body{background:#fff;padding:0}.sheet{border:none;box-shadow:none;max-width:none}.btns,.active-bar{display:none}.clue-list{max-height:none;overflow:visible}.cell.hl,.cell.focus{background:#fff}.blk{-webkit-print-color-adjust:exact;print-color-adjust:exact}}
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
      <button id="btnHint">Reveal Letter</button>
      <button id="btnCheck">Check</button>
      <button id="btnAns">Show Answers</button>
      <button id="btnPrint" class="primary">Print</button>
    </div>
  </div>
  <div class="active-bar" id="activeBar">Click any square or clue to start solving.$reversedNote</div>
  <div class="layout">
    <div class="grid" id="grid"></div>
    <div class="clues">
      <div class="clue-col"><h2>Across</h2><div class="clue-list" id="acrossList"></div></div>
      <div class="clue-col"><h2>Down</h2><div class="clue-list" id="downList"></div></div>
    </div>
  </div>
</div>
<script>
const W=${puzzle.width},H=${puzzle.height};
const CELLS=$cellsJson;
const ACROSS=$acrossJson;
const DOWN=$downJson;
const cellMap=new Map(CELLS.map(c=>[c.x+','+c.y,c]));
const inputs=new Map();
const cellEls=new Map();
let dir='A',selCoord=null,showAns=false,checked=false;
const gridEl=document.getElementById('grid');
const acrossEl=document.getElementById('acrossList');
const downEl=document.getElementById('downList');
const activeBar=document.getElementById('activeBar');
for(let y=0;y<H;y++){
  for(let x=0;x<W;x++){
    const k=x+','+y;
    const info=cellMap.get(k);
    if(!info){const b=document.createElement('div');b.className='blk';gridEl.appendChild(b);continue;}
    const d=document.createElement('div');d.className='cell';
    if(info.n>0){const s=document.createElement('span');s.className='num';s.textContent=info.n;d.appendChild(s);}
    // Multi-letter tiles (e.g. Spanish CH) take their full symbol; single letters advance after one key.
    const need=[...info.a].length;
    const inp=document.createElement('input');inp.className='inp';inp.maxLength=Math.max(1,need);inp.autocomplete='off';
    inp.addEventListener('focus',()=>{if(selCoord===k)return;selCoord=k;updateHighlight();});
    inp.addEventListener('click',()=>{if(selCoord===k){dir=dir==='A'?'D':'A';}else{selCoord=k;}updateHighlight();});
    inp.addEventListener('input',()=>{checked=false;const v=[...inp.value.toUpperCase()];inp.value=v.slice(-Math.max(1,need)).join('');if(v.length>=need)step(1);updateHighlight();});
    inp.addEventListener('keydown',ev=>{
      if(ev.key==='Backspace'&&!inp.value){ev.preventDefault();step(-1);}
      else if(ev.key==='ArrowRight'){ev.preventDefault();dir='A';moveDelta(1,0);}
      else if(ev.key==='ArrowLeft'){ev.preventDefault();dir='A';moveDelta(-1,0);}
      else if(ev.key==='ArrowDown'){ev.preventDefault();dir='D';moveDelta(0,1);}
      else if(ev.key==='ArrowUp'){ev.preventDefault();dir='D';moveDelta(0,-1);}
    });
    d.appendChild(inp);gridEl.appendChild(d);inputs.set(k,inp);cellEls.set(k,d);
  }
}
function findEntry(k,d){const list=d==='A'?ACROSS:DOWN;return list.find(e=>e.c.some(p=>p[0]+','+p[1]===k));}
function activeEntry(){if(!selCoord)return null;return findEntry(selCoord,dir)||findEntry(selCoord,dir==='A'?'D':'A');}
function step(delta){
  const e=activeEntry();if(!e||!selCoord)return;
  const idx=e.c.findIndex(p=>p[0]+','+p[1]===selCoord);
  const nxt=e.c[idx+delta];if(nxt){const nk=nxt[0]+','+nxt[1];selCoord=nk;inputs.get(nk)?.focus();updateHighlight();}
}
function moveDelta(dx,dy){
  if(!selCoord)return;const [x,y]=selCoord.split(',').map(Number);
  const nk=(x+dx)+','+(y+dy);if(inputs.has(nk)){selCoord=nk;inputs.get(nk).focus();updateHighlight();}
}
function buildClues(list,el,d){
  el.innerHTML='';
  for(const e of list){
    const div=document.createElement('div');div.className='clue';div.dataset.key=d+e.n;
    div.textContent=e.n+'. '+e.h;
    div.onclick=()=>{dir=d;selCoord=e.c[0][0]+','+e.c[0][1];inputs.get(selCoord)?.focus();updateHighlight();};
    el.appendChild(div);
  }
}
buildClues(ACROSS,acrossEl,'A');buildClues(DOWN,downEl,'D');
function updateHighlight(){
  const e=activeEntry();
  const hl=new Set(e?e.c.map(p=>p[0]+','+p[1]):[]);
  for(const [k,el] of cellEls){
    const inp=inputs.get(k);const info=cellMap.get(k);
    let cls='cell';
    if(showAns){inp.value=info.a;}
    if(checked&&inp.value){cls+=inp.value.toUpperCase()===info.a?' ok':' bad';}
    else if(k===selCoord){cls+=' focus';}
    else if(hl.has(k)){cls+=' hl';}
    el.className=cls;
  }
  document.querySelectorAll('.clue').forEach(el=>el.classList.remove('sel'));
  if(e){
    const dKey=(ACROSS.includes(e)?'A':'D')+e.n;
    document.querySelector('.clue[data-key="'+dKey+'"]')?.classList.add('sel');
    activeBar.textContent=e.n+(ACROSS.includes(e)?' Across: ':' Down: ')+e.h;
  }
}
document.getElementById('btnHint').onclick=()=>{if(!selCoord)return;const info=cellMap.get(selCoord);if(info){inputs.get(selCoord).value=info.a;checked=false;updateHighlight();}};
document.getElementById('btnCheck').onclick=()=>{checked=true;updateHighlight();};
// Save the solver's own entries while the key is shown and put them back when it's hidden.
let savedEntries=null;
document.getElementById('btnAns').onclick=()=>{
  if(!showAns){savedEntries=new Map();for(const [k,inp] of inputs)savedEntries.set(k,inp.value);}
  showAns=!showAns;checked=false;
  document.getElementById('btnAns').textContent=showAns?'Hide Answers':'Show Answers';
  if(!showAns){for(const [k,inp] of inputs)inp.value=savedEntries?(savedEntries.get(k)||''):'';savedEntries=null;}
  updateHighlight();
};
document.getElementById('btnPrint').onclick=()=>window.print();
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
