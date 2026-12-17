(() => {
  'use strict';

  const SORT_MODES = [
    { id: 'SHUFFLE', label: 'Shuffle' },
    { id: 'ALPHABETICAL', label: 'Sort A–Z' },
    { id: 'HIGH_POINTS', label: 'Sort Pts' },
    { id: 'VOWELS_FIRST', label: 'Vowels' }
  ];

  // Maps language code -> bundled gzipped .lex filename copied from app/src/main/assets/lexicons/
  const BUNDLED_LEXICONS = {
    en: 'en-open.lex',
    es: 'es-starter.lex',
    fr: 'fr-starter.lex',
    de: 'de-starter.lex',
    it: 'it-starter.lex',
    pt: 'pt-starter.lex',
    nl: 'nl-starter.lex',
    pl: 'pl-starter.lex',
    sv: 'sv-starter.lex',
    ru: 'ru-starter.lex',
    el: 'el-starter.lex',
    uk: 'uk-starter.lex',
    'zh-pinyin': 'zh-pinyin-starter.lex',
    'zh-hanzi': 'zh-hanzi-starter.lex',
    'yue-jyutping': 'yue-jyutping-starter.lex',
    'yue-hanzi': 'yue-hanzi-starter.lex'
  };

  let wasm = null;
  let catalog = null;
  let manifestPacks = new Map();
  const loadedLanguages = new Set();

  let matchState = null;
  let draftPlacements = []; // [{ x, y, tileId, blank }]
  let selectedRackTileId = null;
  let cursor = null; // { x, y, dir: 'H' | 'V' }
  let swapMode = false;
  let swapSelectedIds = new Set();
  let sortModeIndex = 0;
  let aiBusy = false;
  let pendingBlankPlacement = null;
  let lastMatchConfig = {
    mode: 'SOLO_AI',
    playerCount: 2,
    preset: 'CLASSIC',
    language: 'en',
    aiLevel: 5,
    aiStyle: 'BALANCED',
    playerName: 'You'
  };

  const el = (id) => document.getElementById(id);

  function callJson(fn, ...args) {
    return JSON.parse(fn(...args));
  }

  function setLoadingMessage(text) {
    const node = el('loading-status');
    if (node) node.textContent = text;
  }

  async function decompressGzip(response) {
    if (typeof DecompressionStream === 'function' && response.body) {
      const ds = new DecompressionStream('gzip');
      const stream = response.body.pipeThrough(ds);
      return await new Response(stream).text();
    }
    // Fallback if browser already auto-decompressed Content-Encoding: gzip
    return await response.text();
  }

  async function fetchLexiconText(langCode) {
    const bundled = BUNDLED_LEXICONS[langCode];
    const candidates = [];
    if (bundled) {
      candidates.push({ url: `lexicons/bundled/${bundled}`, gzipped: true });
    }
    const manifestEntry = manifestPacks.get(langCode);
    if (manifestEntry) {
      candidates.push({ url: `lexicons/${manifestEntry.id}.txt.gz`, gzipped: true });
      if (manifestEntry.url) {
        candidates.push({ url: manifestEntry.url, gzipped: true });
      }
    }
    candidates.push({ url: `lexicons/${langCode}-open.txt.gz`, gzipped: true });

    let lastErr = null;
    for (const candidate of candidates) {
      try {
        const res = await fetch(candidate.url);
        if (!res.ok) continue;
        const buf = await res.arrayBuffer();
        const bytes = new Uint8Array(buf);
        const isGzipMagic = bytes.length >= 2 && bytes[0] === 0x1f && bytes[1] === 0x8b;
        if (isGzipMagic) {
          return await decompressGzip(new Response(buf));
        }
        return new TextDecoder('utf-8').decode(bytes);
      } catch (err) {
        lastErr = err;
      }
    }
    throw lastErr || new Error(`Dictionary pack for "${langCode}" could not be loaded.`);
  }

  async function ensureLanguageLoaded(langCode) {
    if (loadedLanguages.has(langCode)) return;
    const langInfo = catalog?.languages?.find((l) => l.code === langCode);
    const displayName = langInfo ? langInfo.displayName : langCode.toUpperCase();
    const rawText = await fetchLexiconText(langCode);
    const result = callJson(wasm.loadLexicon, langCode, displayName, rawText);
    if (!result.ok) {
      throw new Error(result.error || `Failed to parse dictionary for ${langCode}`);
    }
    loadedLanguages.add(result.languageCode);
  }

  async function loadManifestCatalog() {
    try {
      const res = await fetch('lexicons/manifest.json');
      if (!res.ok) return;
      const data = await res.json();
      if (Array.isArray(data.packs)) {
        for (const pack of data.packs) {
          if (pack.languageCode) manifestPacks.set(pack.languageCode, pack);
        }
      }
    } catch {
      // Manifest is optional when bundled lexicons are present.
    }
  }

  function populateSetupForm() {
    const presetSel = el('cfg-preset');
    presetSel.textContent = '';
    for (const p of catalog.presets) {
      const opt = document.createElement('option');
      opt.value = p.id;
      const tags = [];
      if (p.wrapH && p.wrapV) tags.push('Torus');
      else if (p.wrapH) tags.push('Cylinder');
      if (p.shifty) tags.push('Shifty');
      if (p.fourWay) tags.push('4-Way');
      const suffix = tags.length ? ` · ${tags.join(', ')}` : '';
      opt.textContent = `${p.name}${suffix}`;
      presetSel.appendChild(opt);
    }

    const langSel = el('cfg-language');
    langSel.textContent = '';
    for (const l of catalog.languages) {
      const opt = document.createElement('option');
      opt.value = l.code;
      opt.textContent = l.displayName;
      langSel.appendChild(opt);
    }

    updateAiDifficultyPreview(Number(el('cfg-ai-level').value));
  }

  function updateAiDifficultyPreview(level) {
    const profile = catalog?.aiLevels?.find((p) => p.level === level);
    if (!profile) return;
    el('cfg-ai-label').textContent = profile.label;
    el('cfg-ai-summary').textContent = profile.summary;
  }

  async function startNewMatch(config) {
    lastMatchConfig = { ...config };
    el('board-loading').classList.remove('hidden');
    el('board-grid').classList.add('hidden');
    setLoadingMessage(`Loading ${config.language.toUpperCase()} dictionary…`);

    try {
      await ensureLanguageLoaded(config.language);
      if (config.preset === 'BILINGUAL_EN_ES' && config.language === 'en') {
        await ensureLanguageLoaded('es').catch(() => {});
      }
      const res = callJson(wasm.newMatch, JSON.stringify({
        mode: config.mode,
        playerCount: config.playerCount,
        preset: config.preset,
        language: config.language,
        aiLevel: config.aiLevel,
        aiStyle: config.aiStyle,
        playerName: config.playerName || 'You',
        seed: Date.now()
      }));
      if (!res.ok) {
        throw new Error(res.error || 'Could not start match');
      }
      matchState = res.state;
      draftPlacements = [];
      selectedRackTileId = null;
      cursor = null;
      swapMode = false;
      swapSelectedIds.clear();
      aiBusy = false;

      el('board-loading').classList.add('hidden');
      el('board-grid').classList.remove('hidden');
      setCommentary(null, 'Play your opening word through the ★ start square.');
      renderAll();
      maybeRunAiTurn();
    } catch (err) {
      setLoadingMessage(`Error: ${err.message}`);
    }
  }

  function setCommentary(speaker, text) {
    const container = el('commentary-body');
    container.textContent = '';
    if (speaker) {
      const sp = document.createElement('div');
      sp.className = 'commentary-speaker';
      sp.textContent = speaker;
      container.appendChild(sp);
    }
    const p = document.createElement('p');
    p.style.margin = '0';
    p.textContent = text;
    container.appendChild(p);
  }

  function renderAll() {
    if (!matchState) return;
    renderHeader();
    renderScoreboard();
    renderBanners();
    renderBoard();
    renderRack();
    renderHistory();
    refreshPreview();
    updateActionButtons();
  }

  function renderHeader() {
    const topo = matchState.wrapH && matchState.wrapV
      ? ' · Torus'
      : matchState.wrapH
        ? ' · H-Wrap'
        : '';
    el('active-ruleset-pill').textContent =
      `${matchState.rulesetName} (${matchState.board.width}×${matchState.board.height}${topo})`;
    el('bag-count-badge').textContent = String(matchState.remainingBagCount);
    el('dict-badge').textContent =
      `${matchState.languageCode.toUpperCase()} · ${matchState.dictionaryWordCount.toLocaleString()} words`;
    el('turn-counter').textContent = `Turn ${matchState.turnNumber}`;
  }

  function renderScoreboard() {
    const sb = el('scoreboard');
    sb.textContent = '';
    for (const seat of matchState.seats) {
      const card = document.createElement('div');
      card.className = 'seat-card';
      if (seat.isActive) card.classList.add('active');
      if (seat.resigned) card.classList.add('resigned');

      const info = document.createElement('div');
      info.className = 'seat-info';

      const name = document.createElement('div');
      name.className = 'seat-name';
      name.textContent = seat.displayName;

      const meta = document.createElement('div');
      meta.className = 'seat-meta';
      const role = seat.kind === 'AI' ? `AI Lv.${seat.aiTier}` : 'Human';
      const status = seat.resigned
        ? 'Resigned'
        : seat.isActive
          ? (seat.kind === 'AI' ? 'Thinking…' : 'Your turn')
          : `${seat.rackCount} tiles`;
      meta.textContent = `${role} · ${status}`;

      info.appendChild(name);
      info.appendChild(meta);

      const score = document.createElement('div');
      score.className = 'seat-score';
      score.textContent = String(seat.score);

      card.appendChild(info);
      card.appendChild(score);
      sb.appendChild(card);
    }
  }

  function renderBanners() {
    const shiftyBanner = el('shifty-banner');
    if (matchState.shiftyEnabled && matchState.pendingShift && matchState.status === 'IN_PROGRESS') {
      const s = matchState.pendingShift;
      const where = s.kind === 'RING'
        ? `Ring (${s.ringSize}×${s.ringSize})`
        : `${s.axis === 'HORIZONTAL' ? 'Row' : 'Column'} ${s.index + 1}`;
      const dir = s.direction.toLowerCase();
      const turns = s.turnsUntil === 1 ? 'after this turn' : `in ${s.turnsUntil} turns`;
      shiftyBanner.textContent = `Shifty Board: ${where} shifts ${dir} ${turns}.`;
      shiftyBanner.classList.remove('hidden');
    } else {
      shiftyBanner.classList.add('hidden');
    }

    const overBanner = el('gameover-banner');
    if (matchState.status === 'FINISHED') {
      overBanner.textContent = '';
      const msg = document.createElement('span');
      const sorted = [...matchState.seats].sort((a, b) => b.score - a.score);
      const leader = sorted[0];
      const tied = sorted.length > 1 && sorted[0].score === sorted[1].score;
      const headline = tied ? `Draw (${leader.score} pts)` : `${leader.displayName} wins (${leader.score} pts)`;
      msg.textContent = `Match Over — ${headline}. ${matchState.endReason || ''}`.trim();

      const rematchBtn = document.createElement('button');
      rematchBtn.type = 'button';
      rematchBtn.className = 'btn btn-primary btn-sm';
      rematchBtn.textContent = 'Play Again';
      rematchBtn.addEventListener('click', () => startNewMatch(lastMatchConfig));

      overBanner.appendChild(msg);
      overBanner.appendChild(rematchBtn);
      overBanner.classList.remove('hidden');
    } else {
      overBanner.classList.add('hidden');
    }
  }

  function isInShiftHighlight(x, y) {
    const s = matchState?.pendingShift;
    if (!s) return false;
    if (s.kind === 'RING') {
      const maxX = s.ringMinX + s.ringSize - 1;
      const maxY = s.ringMinY + s.ringSize - 1;
      const onH = (y === s.ringMinY || y === maxY) && x >= s.ringMinX && x <= maxX;
      const onV = (x === s.ringMinX || x === maxX) && y >= s.ringMinY && y <= maxY;
      return onH || onV;
    }
    return s.axis === 'HORIZONTAL' ? y === s.index : x === s.index;
  }

  function renderBoard() {
    const grid = el('board-grid');
    const b = matchState.board;
    grid.style.setProperty('--cols', String(b.width));
    grid.style.setProperty('--rows', String(b.height));
    grid.textContent = '';

    const startSet = new Set(b.startZone.map((c) => `${c.x},${c.y}`));
    const bonusMap = new Map(b.bonuses.map((bn) => [`${bn.x},${bn.y}`, bn]));
    const placedMap = new Map(b.tiles.map((t) => [`${t.x},${t.y}`, t]));
    const draftMap = new Map(draftPlacements.map((d) => [`${d.x},${d.y}`, d]));
    const rackMap = new Map(matchState.rack.map((t) => [t.id, t]));

    for (let y = 0; y < b.height; y++) {
      for (let x = 0; x < b.width; x++) {
        const key = `${x},${y}`;
        const cell = document.createElement('div');
        cell.className = 'cell';
        cell.setAttribute('role', 'gridcell');
        cell.dataset.x = String(x);
        cell.dataset.y = String(y);

        const bonus = bonusMap.get(key);
        if (bonus) cell.classList.add(`bonus-${bonus.type}`);
        if (startSet.has(key)) cell.classList.add('is-start');
        if (isInShiftHighlight(x, y)) cell.classList.add('shift-highlight');

        const placed = placedMap.get(key);
        const draft = draftMap.get(key);

        if (placed) {
          cell.classList.add('has-tile');
          cell.appendChild(createBoardTileNode(placed.symbol, placed.points, placed.isBlank, false, placed.isLastTurn));
        } else if (draft) {
          cell.classList.add('has-tile');
          const tileObj = rackMap.get(draft.tileId);
          const sym = tileObj?.isBlank ? (draft.blank || '?') : (tileObj?.symbol || '');
          const pts = tileObj?.points ?? 0;
          const tileNode = createBoardTileNode(sym, pts, Boolean(tileObj?.isBlank), true, false);
          tileNode.draggable = true;
          tileNode.addEventListener('dragstart', (ev) => {
            ev.dataTransfer.setData('text/plain', JSON.stringify({ from: 'board', x, y, tileId: draft.tileId }));
          });
          cell.appendChild(tileNode);
        } else {
          if (cursor && cursor.x === x && cursor.y === y) {
            cell.classList.add('cursor-active');
            const arrow = document.createElement('span');
            arrow.className = 'cursor-arrow';
            arrow.textContent = cursor.dir === 'H' ? '→' : '↓';
            cell.appendChild(arrow);
          } else if (startSet.has(key)) {
            const lbl = document.createElement('span');
            lbl.className = 'cell-bonus-label';
            lbl.textContent = '★';
            cell.appendChild(lbl);
          } else if (bonus) {
            const lbl = document.createElement('span');
            lbl.className = 'cell-bonus-label';
            lbl.textContent = bonus.code;
            cell.appendChild(lbl);
          }
        }

        cell.addEventListener('click', () => handleCellClick(x, y, bonus, placed, draft));
        cell.addEventListener('dragover', (ev) => {
          if (!placed && bonus?.type !== 'BLOCKED') ev.preventDefault();
        });
        cell.addEventListener('drop', (ev) => {
          ev.preventDefault();
          handleCellDrop(ev, x, y, bonus, placed, draft);
        });

        grid.appendChild(cell);
      }
    }
  }

  function createBoardTileNode(symbol, points, isBlank, isDraft, isLastTurn) {
    const node = document.createElement('div');
    node.className = 'board-tile';
    if (isDraft) node.classList.add('is-draft');
    if (isLastTurn) node.classList.add('is-last-turn');
    if (isBlank) node.classList.add('is-blank');

    const letter = document.createElement('span');
    letter.className = symbol.length > 1 ? 'tile-letter digraph' : 'tile-letter';
    letter.textContent = symbol;

    const pts = document.createElement('span');
    pts.className = 'tile-points';
    pts.textContent = isBlank ? '' : String(points);

    node.appendChild(letter);
    node.appendChild(pts);
    return node;
  }

  function renderRack() {
    const row = el('rack-row');
    row.textContent = '';
    const draftIds = new Set(draftPlacements.map((d) => d.tileId));
    const humanCanAct = canHumanAct();

    for (const tile of matchState.rack) {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'rack-tile';
      btn.setAttribute('role', 'listitem');
      const isPlaced = draftIds.has(tile.id);
      if (isPlaced) btn.classList.add('placed-draft');
      if (!swapMode && selectedRackTileId === tile.id) btn.classList.add('selected');
      if (swapMode && swapSelectedIds.has(tile.id)) btn.classList.add('swap-picked');

      const letter = document.createElement('span');
      const sym = tile.isBlank ? '?' : tile.symbol;
      letter.className = sym.length > 1 ? 'tile-letter digraph' : 'tile-letter';
      letter.textContent = sym;

      const pts = document.createElement('span');
      pts.className = 'tile-points';
      pts.textContent = tile.isBlank ? '0' : String(tile.points);

      btn.appendChild(letter);
      btn.appendChild(pts);

      btn.draggable = humanCanAct && !isPlaced && !swapMode;
      btn.addEventListener('dragstart', (ev) => {
        ev.dataTransfer.setData('text/plain', JSON.stringify({ from: 'rack', tileId: tile.id }));
      });
      btn.addEventListener('click', () => handleRackTileClick(tile, isPlaced));

      row.appendChild(btn);
    }

    el('swap-banner').classList.toggle('hidden', !swapMode);
    el('btn-swap-confirm').disabled = swapSelectedIds.size === 0;
  }

  function renderHistory() {
    const list = el('history-list');
    list.textContent = '';
    if (!matchState.history.length) {
      const li = document.createElement('li');
      li.className = 'muted';
      li.textContent = 'No turns played yet.';
      list.appendChild(li);
      return;
    }
    for (const item of matchState.history) {
      const li = document.createElement('li');
      li.className = 'history-item';

      const left = document.createElement('div');
      const who = document.createElement('span');
      who.className = 'muted';
      who.textContent = `#${item.turnNumber} ${item.playerName}: `;

      const what = document.createElement('span');
      what.className = 'history-words';
      if (item.action === 'PLAY') {
        what.textContent = item.words.map((w) => w.word).join(', ');
      } else if (item.action === 'SWAP') {
        what.textContent = 'Swapped tiles';
      } else if (item.action === 'PASS') {
        what.textContent = 'Passed';
      } else {
        what.textContent = 'Resigned';
      }

      left.appendChild(who);
      left.appendChild(what);

      const right = document.createElement('span');
      right.className = 'history-pts';
      right.textContent = item.scoreDelta > 0 ? `+${item.scoreDelta}` : '0';

      li.appendChild(left);
      li.appendChild(right);
      list.appendChild(li);
    }
  }

  function canHumanAct() {
    return Boolean(
      matchState &&
      matchState.status === 'IN_PROGRESS' &&
      !matchState.activeIsAi &&
      !aiBusy
    );
  }

  function handleRackTileClick(tile, isPlaced) {
    if (!canHumanAct()) return;
    if (swapMode) {
      if (swapSelectedIds.has(tile.id)) swapSelectedIds.delete(tile.id);
      else swapSelectedIds.add(tile.id);
      renderRack();
      return;
    }
    if (isPlaced) {
      // Recall this tile from the board
      draftPlacements = draftPlacements.filter((d) => d.tileId !== tile.id);
      selectedRackTileId = tile.id;
      renderAll();
      return;
    }
    selectedRackTileId = selectedRackTileId === tile.id ? null : tile.id;
    renderRack();
  }

  function handleCellClick(x, y, bonus, placed, draft) {
    if (placed) {
      openTileInspector(x, y);
      return;
    }
    if (!canHumanAct() || swapMode) return;
    if (bonus?.type === 'BLOCKED') return;

    if (draft) {
      draftPlacements = draftPlacements.filter((d) => !(d.x === x && d.y === y));
      selectedRackTileId = draft.tileId;
      renderAll();
      return;
    }

    if (selectedRackTileId !== null) {
      placeTileAt(selectedRackTileId, x, y);
      selectedRackTileId = null;
      return;
    }

    // Set or toggle typing cursor
    if (cursor && cursor.x === x && cursor.y === y) {
      cursor = { x, y, dir: cursor.dir === 'H' ? 'V' : 'H' };
    } else {
      cursor = { x, y, dir: cursor ? cursor.dir : 'H' };
    }
    renderBoard();
  }

  function handleCellDrop(ev, x, y, bonus, placed, draft) {
    if (!canHumanAct() || swapMode || placed || bonus?.type === 'BLOCKED') return;
    let payload = null;
    try {
      payload = JSON.parse(ev.dataTransfer.getData('text/plain'));
    } catch {
      return;
    }
    if (!payload || typeof payload.tileId !== 'number') return;
    if (draft) {
      draftPlacements = draftPlacements.filter((d) => !(d.x === x && d.y === y));
    }
    if (payload.from === 'board') {
      draftPlacements = draftPlacements.filter((d) => d.tileId !== payload.tileId);
    }
    placeTileAt(payload.tileId, x, y);
  }

  function placeTileAt(tileId, x, y, blankOverride = null) {
    const tile = matchState.rack.find((t) => t.id === tileId);
    if (!tile) return;
    if (tile.isBlank && !blankOverride) {
      pendingBlankPlacement = { tileId, x, y };
      openBlankPicker();
      return;
    }
    draftPlacements = draftPlacements.filter((d) => d.tileId !== tileId && !(d.x === x && d.y === y));
    draftPlacements.push({
      x,
      y,
      tileId,
      blank: tile.isBlank ? blankOverride : ''
    });
    renderAll();
  }

  function advanceCursorFrom(x, y, dir) {
    const b = matchState.board;
    const occupied = new Set([
      ...b.tiles.map((t) => `${t.x},${t.y}`),
      ...draftPlacements.map((d) => `${d.x},${d.y}`),
      ...b.bonuses.filter((bn) => bn.type === 'BLOCKED').map((bn) => `${bn.x},${bn.y}`)
    ]);
    let nx = x;
    let ny = y;
    const maxSteps = Math.max(b.width, b.height);
    for (let step = 0; step < maxSteps; step++) {
      if (dir === 'H') {
        nx = matchState.wrapH ? (nx + 1) % b.width : nx + 1;
        if (nx >= b.width) return null;
      } else {
        ny = matchState.wrapV ? (ny + 1) % b.height : ny + 1;
        if (ny >= b.height) return null;
      }
      if (!occupied.has(`${nx},${ny}`)) return { x: nx, y: ny, dir };
    }
    return null;
  }

  function handleKeyDown(ev) {
    if (!canHumanAct() || swapMode) return;
    // Ignore typing inside modals or input fields
    if (ev.target && ['INPUT', 'SELECT', 'TEXTAREA'].includes(ev.target.tagName)) return;
    if (!el('modal-new-match').classList.contains('hidden') ||
        !el('modal-blank').classList.contains('hidden') ||
        !el('modal-lookup').classList.contains('hidden') ||
        !el('modal-bag').classList.contains('hidden') ||
        !el('modal-handoff').classList.contains('hidden')) {
      return;
    }

    if (ev.key === 'Escape') {
      if (draftPlacements.length) {
        recallDraft();
        ev.preventDefault();
      }
      return;
    }
    if (ev.key === 'Enter') {
      if (draftPlacements.length && !el('btn-play').disabled) {
        commitPlay();
        ev.preventDefault();
      }
      return;
    }
    if (ev.key === ' ') {
      ev.preventDefault();
      cycleSortRack();
      return;
    }
    if (ev.key === 'Backspace') {
      if (draftPlacements.length) {
        const last = draftPlacements.pop();
        cursor = { x: last.x, y: last.y, dir: cursor ? cursor.dir : 'H' };
        renderAll();
        ev.preventDefault();
      }
      return;
    }
    if (!cursor) return;

    const typed = ev.key.toUpperCase();
    if (typed.length !== 1 || ev.ctrlKey || ev.metaKey || ev.altKey) return;

    const draftIds = new Set(draftPlacements.map((d) => d.tileId));
    const available = matchState.rack.filter((t) => !draftIds.has(t.id));
    let matchTile = available.find((t) => !t.isBlank && t.symbol.toUpperCase() === typed);
    let blankAssign = null;
    if (!matchTile) {
      const blankTile = available.find((t) => t.isBlank);
      if (blankTile && matchState.blankChoices.includes(typed)) {
        matchTile = blankTile;
        blankAssign = typed;
      }
    }
    if (!matchTile) return;

    ev.preventDefault();
    const { x, y, dir } = cursor;
    placeTileAt(matchTile.id, x, y, blankAssign);
    cursor = advanceCursorFrom(x, y, dir);
    renderBoard();
  }

  let lastPreviewValid = false;
  let lastPreviewScore = 0;

  function refreshPreview() {
    const bar = el('preview-bar');
    const textEl = el('preview-text');
    const scoreEl = el('preview-score');
    bar.classList.remove('is-valid', 'is-invalid');
    scoreEl.classList.add('hidden');
    lastPreviewValid = false;
    lastPreviewScore = 0;

    if (!matchState || matchState.status !== 'IN_PROGRESS') {
      textEl.textContent = matchState?.endReason || 'Match finished.';
      return;
    }
    if (matchState.activeIsAi) {
      textEl.textContent = 'AI is evaluating board plays in WebAssembly…';
      return;
    }
    if (!draftPlacements.length) {
      textEl.textContent = 'Tap a rack tile then a square, drag tiles onto the board, or click a square and type.';
      return;
    }

    const res = callJson(wasm.previewMove, JSON.stringify(draftPlacements));
    if (res.valid) {
      lastPreviewValid = true;
      lastPreviewScore = res.totalScore;
      bar.classList.add('is-valid');
      const wordList = (res.words || []).map((w) => `${w.word} (${w.score})`).join(' + ');
      const bingo = res.fullRackBonus > 0 ? ` + Full-Rack Bonus (${res.fullRackBonus})` : '';
      textEl.textContent = `${wordList}${bingo}`;
      scoreEl.textContent = `+${res.totalScore} pts`;
      scoreEl.classList.remove('hidden');
    } else {
      bar.classList.add('is-invalid');
      textEl.textContent = res.reason || 'Invalid placement';
    }
  }

  function updateActionButtons() {
    const human = canHumanAct();
    const playBtn = el('btn-play');
    playBtn.disabled = !(human && lastPreviewValid && !swapMode);
    playBtn.textContent = lastPreviewValid ? `Play +${lastPreviewScore}` : 'Play';

    el('btn-recall').disabled = !(human && draftPlacements.length > 0);
    el('btn-sort').disabled = !human;
    el('btn-hint').disabled = !(human && !swapMode);
    const canSwap = human && matchState.remainingBagCount >= matchState.minBagSizeForSwap;
    el('btn-swap').disabled = !canSwap;
    el('btn-pass').disabled = !(human && !swapMode);
    el('btn-resign').disabled = !human;
  }

  function recallDraft() {
    draftPlacements = [];
    selectedRackTileId = null;
    renderAll();
  }

  function commitPlay() {
    if (!canHumanAct() || !lastPreviewValid) return;
    const prevSeat = matchState.activeSeatIndex;
    const res = callJson(wasm.playMove, JSON.stringify(draftPlacements));
    if (!res.ok) {
      setCommentary(null, res.error || 'Could not play move.');
      return;
    }
    matchState = res.state;
    draftPlacements = [];
    selectedRackTileId = null;
    cursor = null;
    if (res.commentary) {
      setCommentary(res.commentarySpeaker, res.commentary);
    }
    renderAll();
    maybePromptHandoff(prevSeat);
    maybeRunAiTurn();
  }

  function confirmSwap() {
    if (!canHumanAct() || swapSelectedIds.size === 0) return;
    const prevSeat = matchState.activeSeatIndex;
    const csv = Array.from(swapSelectedIds).join(',');
    const res = callJson(wasm.swapTiles, csv);
    if (!res.ok) {
      setCommentary(null, res.error || 'Could not swap tiles.');
      return;
    }
    swapMode = false;
    swapSelectedIds.clear();
    draftPlacements = [];
    matchState = res.state;
    if (res.commentary) setCommentary(res.commentarySpeaker, res.commentary);
    renderAll();
    maybePromptHandoff(prevSeat);
    maybeRunAiTurn();
  }

  function passTurn() {
    if (!canHumanAct()) return;
    const prevSeat = matchState.activeSeatIndex;
    const res = callJson(wasm.passTurn);
    if (!res.ok) return;
    draftPlacements = [];
    selectedRackTileId = null;
    cursor = null;
    matchState = res.state;
    if (res.commentary) setCommentary(res.commentarySpeaker, res.commentary);
    renderAll();
    maybePromptHandoff(prevSeat);
    maybeRunAiTurn();
  }

  function resignMatch() {
    if (!canHumanAct()) return;
    if (!window.confirm('Resign the current match?')) return;
    const res = callJson(wasm.resignMatch);
    if (!res.ok) return;
    draftPlacements = [];
    matchState = res.state;
    renderAll();
  }

  function requestHint() {
    if (!canHumanAct()) return;
    el('btn-hint').disabled = true;
    setTimeout(() => {
      const res = callJson(wasm.suggestHint, 900);
      if (res.ok && res.found && Array.isArray(res.placements)) {
        draftPlacements = res.placements.map((p) => ({
          x: p.x,
          y: p.y,
          tileId: p.tileId,
          blank: p.blank || ''
        }));
        setCommentary('Coach Hint', `Try ${(res.words || []).join(' + ')} for +${res.score} pts.`);
        renderAll();
      } else {
        setCommentary('Coach Hint', res.reason || 'No legal word found with this rack.');
        updateActionButtons();
      }
    }, 20);
  }

  function cycleSortRack() {
    if (!canHumanAct()) return;
    const mode = SORT_MODES[sortModeIndex % SORT_MODES.length];
    sortModeIndex = (sortModeIndex + 1) % SORT_MODES.length;
    const res = callJson(wasm.sortRack, mode.id);
    if (res.ok) {
      matchState = res.state;
      const next = SORT_MODES[sortModeIndex % SORT_MODES.length];
      el('btn-sort').textContent = next.label;
      renderRack();
    }
  }

  function maybePromptHandoff(prevSeat) {
    if (lastMatchConfig.mode !== 'PASS_AND_PLAY') return;
    if (!matchState || matchState.status !== 'IN_PROGRESS') return;
    if (matchState.activeSeatIndex === prevSeat) return;
    const nextSeat = matchState.seats[matchState.activeSeatIndex];
    if (!nextSeat || nextSeat.kind !== 'HUMAN') return;
    el('handoff-title').textContent = `Pass to ${nextSeat.displayName}`;
    el('handoff-subtitle').textContent = 'Hand over the device before revealing the next rack.';
    el('modal-handoff').classList.remove('hidden');
  }

  function maybeRunAiTurn() {
    if (!matchState || matchState.status !== 'IN_PROGRESS' || !matchState.activeIsAi || aiBusy) return;
    aiBusy = true;
    updateActionButtons();
    refreshPreview();

    setTimeout(() => {
      const res = callJson(wasm.computeAiTurn, 1100);
      aiBusy = false;
      if (res.ok && res.state) {
        matchState = res.state;
        if (res.decisionKind === 'PLAY' && res.words?.length) {
          setCommentary(res.speaker, `Played ${res.words.join(', ')} for +${res.score} pts.`);
        } else if (res.decisionKind === 'SWAP') {
          setCommentary(res.speaker, 'Swapped tiles from the bag.');
        } else {
          setCommentary(res.speaker, 'Passed the turn.');
        }
        renderAll();
        if (matchState.status === 'IN_PROGRESS' && matchState.activeIsAi) {
          maybeRunAiTurn();
        }
      } else {
        renderAll();
      }
    }, 180);
  }

  function openBlankPicker() {
    const grid = el('blank-grid');
    grid.textContent = '';
    for (const sym of matchState.blankChoices) {
      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'blank-choice-btn';
      btn.textContent = sym;
      btn.addEventListener('click', () => {
        el('modal-blank').classList.add('hidden');
        if (pendingBlankPlacement) {
          const { tileId, x, y } = pendingBlankPlacement;
          pendingBlankPlacement = null;
          placeTileAt(tileId, x, y, sym);
        }
      });
      grid.appendChild(btn);
    }
    el('modal-blank').classList.remove('hidden');
  }

  function openBagModal() {
    if (!matchState) return;
    const data = callJson(wasm.getBagTracker);
    if (!data.ok) return;

    const summary = el('bag-summary');
    summary.textContent = '';
    const stats = [
      `Bag: ${data.bagCount}`,
      `Unseen Total: ${data.totalUnseen}`,
      `Vowels: ${data.vowelCount}`,
      `Consonants: ${data.consonantCount}`,
      `Blanks: ${data.blankCount}`
    ];
    for (const s of stats) {
      const pill = document.createElement('span');
      pill.className = 'pill';
      pill.textContent = s;
      summary.appendChild(pill);
    }

    const grid = el('bag-grid');
    grid.textContent = '';
    for (const entry of data.entries) {
      const cell = document.createElement('div');
      cell.className = 'bag-cell';
      if (entry.remaining === 0) cell.classList.add('empty');

      const sym = document.createElement('div');
      sym.className = 'bag-cell-sym';
      sym.textContent = entry.symbol;

      const cnt = document.createElement('div');
      cnt.className = 'bag-cell-cnt';
      cnt.textContent = `${entry.remaining}/${entry.total}`;

      cell.appendChild(sym);
      cell.appendChild(cnt);
      grid.appendChild(cell);
    }
    el('modal-bag').classList.remove('hidden');
  }

  function openTileInspector(x, y) {
    const data = callJson(wasm.inspectSquare, x, y);
    if (!data.ok || !data.hasTile) return;
    const body = el('inspect-body');
    body.textContent = '';

    const head = document.createElement('p');
    head.style.margin = '0 0 8px';
    const ptsLabel = data.isBlank ? '0 pts (blank)' : `${data.points} pts`;
    head.textContent = `Tile "${data.symbol}" (${ptsLabel}) · Played by ${data.placedByName} on Turn ${data.placedOnTurn}`;
    body.appendChild(head);

    for (const w of data.words || []) {
      const box = document.createElement('div');
      box.className = 'inspect-formula';
      const strong = document.createElement('strong');
      strong.textContent = `${w.word} — ${w.score} pts`;
      const formula = document.createElement('div');
      formula.className = 'muted';
      formula.textContent = w.formula;
      box.appendChild(strong);
      box.appendChild(formula);
      body.appendChild(box);
    }

    el('modal-inspect').classList.remove('hidden');
  }

  function bindUiEvents() {
    el('btn-new-match').addEventListener('click', () => {
      el('modal-new-match').classList.remove('hidden');
    });
    el('btn-bag').addEventListener('click', openBagModal);
    el('btn-lookup').addEventListener('click', () => {
      el('modal-lookup').classList.remove('hidden');
      el('lookup-input').focus();
    });
    el('btn-theme').addEventListener('click', () => {
      const root = document.documentElement;
      const next = root.dataset.theme === 'dark' ? 'light' : 'dark';
      root.dataset.theme = next;
      el('btn-theme').textContent = next === 'dark' ? '☀' : '☾';
      try { localStorage.setItem('cw-theme', next); } catch {}
    });

    el('btn-play').addEventListener('click', commitPlay);
    el('btn-recall').addEventListener('click', recallDraft);
    el('btn-sort').addEventListener('click', cycleSortRack);
    el('btn-hint').addEventListener('click', requestHint);
    el('btn-swap').addEventListener('click', () => {
      if (!canHumanAct()) return;
      draftPlacements = [];
      selectedRackTileId = null;
      swapMode = true;
      swapSelectedIds.clear();
      renderAll();
    });
    el('btn-swap-cancel').addEventListener('click', () => {
      swapMode = false;
      swapSelectedIds.clear();
      renderRack();
      updateActionButtons();
    });
    el('btn-swap-confirm').addEventListener('click', confirmSwap);
    el('btn-pass').addEventListener('click', passTurn);
    el('btn-resign').addEventListener('click', resignMatch);

    el('btn-handoff-reveal').addEventListener('click', () => {
      el('modal-handoff').classList.add('hidden');
    });

    el('cfg-mode').addEventListener('change', (ev) => {
      const isAi = ev.target.value === 'SOLO_AI';
      el('cfg-ai-section').classList.toggle('hidden', !isAi);
      el('cfg-style-field').classList.toggle('hidden', !isAi);
    });
    el('cfg-ai-level').addEventListener('input', (ev) => {
      updateAiDifficultyPreview(Number(ev.target.value));
    });

    el('cfg-custom-dict').addEventListener('change', async (ev) => {
      const file = ev.target.files?.[0];
      if (!file) return;
      const lang = el('cfg-language').value || 'en';
      const buf = await file.arrayBuffer();
      const bytes = new Uint8Array(buf);
      const isGzip = bytes.length >= 2 && bytes[0] === 0x1f && bytes[1] === 0x8b;
      const text = isGzip
        ? await decompressGzip(new Response(buf))
        : new TextDecoder('utf-8').decode(bytes);
      const res = callJson(wasm.loadLexicon, lang, file.name, text);
      if (res.ok) {
        loadedLanguages.add(res.languageCode);
        setCommentary('Dictionary', `Loaded ${res.wordCount.toLocaleString()} words from ${file.name}.`);
      }
    });

    el('new-match-form').addEventListener('submit', async (ev) => {
      ev.preventDefault();
      el('modal-new-match').classList.add('hidden');
      await startNewMatch({
        mode: el('cfg-mode').value,
        playerCount: Number(el('cfg-players').value),
        preset: el('cfg-preset').value,
        language: el('cfg-language').value,
        aiLevel: Number(el('cfg-ai-level').value),
        aiStyle: el('cfg-ai-style').value,
        playerName: el('cfg-player-name').value.trim() || 'You'
      });
    });

    el('lookup-form').addEventListener('submit', (ev) => {
      ev.preventDefault();
      const word = el('lookup-input').value.trim();
      if (!word) return;
      const res = callJson(wasm.lookupWord, word);
      const out = el('lookup-result');
      out.classList.remove('valid', 'invalid');
      if (res.ok && res.valid) {
        out.classList.add('valid');
        out.textContent = `"${res.word}" is a valid word in the active dictionary.`;
      } else {
        out.classList.add('invalid');
        out.textContent = `"${res.word || word.toUpperCase()}" is not in the active dictionary.`;
      }
    });

    document.querySelectorAll('.modal-close').forEach((btn) => {
      btn.addEventListener('click', () => {
        const target = btn.dataset.close;
        if (target) el(target).classList.add('hidden');
      });
    });
    document.querySelectorAll('.modal-backdrop').forEach((backdrop) => {
      backdrop.addEventListener('click', (ev) => {
        if (ev.target === backdrop && backdrop.id !== 'modal-handoff') {
          backdrop.classList.add('hidden');
        }
      });
    });

    window.addEventListener('keydown', handleKeyDown);
  }

  async function boot(api) {
    wasm = api;
    try {
      const savedTheme = localStorage.getItem('cw-theme');
      if (savedTheme === 'light' || savedTheme === 'dark') {
        document.documentElement.dataset.theme = savedTheme;
        el('btn-theme').textContent = savedTheme === 'dark' ? '☀' : '☾';
      }
    } catch {}

    bindUiEvents();
    catalog = callJson(wasm.init, Date.now());
    populateSetupForm();
    await loadManifestCatalog();
    await startNewMatch(lastMatchConfig);
  }

  if (window.cwWasm) {
    boot(window.cwWasm);
  } else {
    window.addEventListener('cw-wasm-ready', (ev) => boot(ev.detail), { once: true });
  }
})();
