import assert from 'node:assert/strict';
import fs from 'node:fs';
import { createRequire } from 'node:module';
import test from 'node:test';
import zlib from 'node:zlib';

import './build/compileSync/wasmJs/main/productionExecutable/kotlin/competitive-words-wasm.mjs';

const require = createRequire(import.meta.url);
const { CwMultiplayerManager } = require('./src/wasmJsMain/resources/multiplayer.js');

const api = globalThis.cwWasm;
const englishLexText = zlib
  .gunzipSync(fs.readFileSync('app/src/main/assets/lexicons/en-open.lex'))
  .toString('utf8');
const spanishLexText = zlib
  .gunzipSync(fs.readFileSync('app/src/main/assets/lexicons/es-starter.lex'))
  .toString('utf8');

function j(str) {
  return JSON.parse(str);
}

test('Wasm bridge initializes full unified catalog (modes, 29 items, presets, 16 languages, 12 AI levels, themes, drills & palette tokens) without Classic labels', () => {
  assert.ok(api, 'globalThis.cwWasm should be registered');
  const catalog = j(api.init(2026));
  assert.equal(catalog.ok, true);
  assert.equal(catalog.defaultModeId, 'STANDARD');
  assert.equal(catalog.modeCategories.length, 4);
  assert.ok(catalog.modes.length >= 20);
  assert.equal(catalog.items.length, 29, 'All 29 Android Item Mode items should be exported from core GameCatalog');
  for (const it of catalog.items) {
    assert.ok(it.name && it.name.length > 0, `Item ${it.type} missing name`);
    assert.ok(it.description && it.description.length > 0, `Item ${it.type} missing description`);
  }
  assert.ok(catalog.presets.length >= 12);
  assert.equal(catalog.presets[0].name, 'Standard 15×15');
  assert.equal(catalog.languages.length, 16);
  for (const lang of catalog.languages) {
    assert.ok(lang.lexiconFile && lang.lexiconFile.endsWith('.lex'), `Language ${lang.code} missing lexiconFile`);
  }
  assert.equal(catalog.aiLevels.length, 12);
  assert.equal(catalog.aiStyles.length, 4);
  assert.ok(catalog.aiStyles.some((s) => s.id === 'WORDSMITH' && s.label === 'Wordsmith'));
  assert.equal(catalog.sortModes.length, 4);
  assert.equal(catalog.themeCategories.length, 6);
  assert.equal(catalog.practiceSubModes.length, 4);
  assert.equal(catalog.practiceModes.length, 4);
  assert.equal(catalog.curatedDecks.length, 6);
  assert.equal(catalog.gridlockSizes.length, 3);
  assert.equal(catalog.boardSizes.length, 3);
  assert.equal(catalog.quickReactions.length, 5);
  assert.equal(catalog.themeTokens.bonus.tw, '#9a2b00');
  assert.match(catalog.todayIsoDate, /^\d{4}-\d{2}-\d{2}$/);

  // Ensure zero user-facing "Classic" wording in unified catalog or web HTML/JS copy
  const visibleCatalogStrings = [
    ...catalog.modeCategories.map((c) => c.title),
    ...catalog.modes.flatMap((m) => [m.title, m.shortTitle, m.description, m.welcomeMessage]),
    ...catalog.presets.map((p) => p.name),
    ...catalog.gridlockSizes.flatMap((g) => [g.label, g.summary]),
    ...catalog.boardSizes.map((b) => b.label),
    ...catalog.items.flatMap((i) => [i.name, i.description])
  ];
  for (const text of visibleCatalogStrings) {
    assert.equal(/classic/i.test(text), false, `Found unwanted "Classic" wording in catalog: "${text}"`);
  }
  const indexHtml = fs.readFileSync('web/src/wasmJsMain/resources/index.html', 'utf8');
  assert.equal(/classic/i.test(indexHtml), false, 'index.html must not refer to Standard mode as Classic');
});

test('Wasm engine loads ranked English & Spanish lexicons and validates words', () => {
  const en = j(api.loadLexicon('en', 'English (Open)', englishLexText));
  assert.equal(en.ok, true);
  assert.equal(en.languageCode, 'en');
  assert.ok(en.wordCount > 100000, `Expected >100k English words, got ${en.wordCount}`);
  assert.equal(en.hasRanks, true);

  const es = j(api.loadLexicon('es', 'Español', spanishLexText));
  assert.equal(es.ok, true);
  assert.equal(es.languageCode, 'es');
  assert.ok(es.wordCount > 500);
});

test('Standard mode: human + AI turn cycle, hint, bag tracker, tile inspection, Shifty & Torus', () => {
  assert.equal(api.newMatch, undefined);
  const started = j(
    api.startMode(
      JSON.stringify({
        gameMode: 'STANDARD',
        mode: 'SOLO_AI',
        playerCount: 2,
        preset: 'STANDARD',
        language: 'en',
        aiLevel: 6,
        aiStyle: 'BALANCED',
        playerName: 'Tester',
        seed: 42
      })
    )
  );
  assert.equal(started.ok, true);
  assert.equal(started.state.modeFamily, 'STANDARD');
  assert.equal(started.state.rulesetName, 'Standard 15×15');
  assert.equal(started.state.board.width, 15);
  assert.equal(started.state.rack.length, 7);

  assert.equal(j(api.lookupWord('quartz')).valid, true);
  assert.equal(j(api.lookupWord('zzzqqqxxx')).valid, false);

  const hint = j(api.suggestHint(1000));
  assert.equal(hint.ok, true);
  assert.equal(hint.found, true);

  const preview = j(api.previewMove(JSON.stringify(hint.placements)));
  assert.equal(preview.valid, true);
  assert.equal(preview.totalScore, hint.score);
  assert.ok(preview.breakdowns.length >= 1);

  const played = j(api.playMove(JSON.stringify(hint.placements)));
  assert.equal(played.ok, true);
  assert.equal(played.state.activeIsAi, true);

  const aiTurn = j(api.computeAiTurn(1200));
  assert.equal(aiTurn.ok, true);
  assert.equal(aiTurn.state.activeIsAi, false);
  assert.equal(aiTurn.state.turnNumber, 3);

  const bag = j(api.getBagTracker());
  assert.equal(bag.ok, true);
  assert.ok(bag.totalUnseen > 0);

  const first = hint.placements[0];
  const inspected = j(api.inspectSquare(first.x, first.y));
  assert.equal(inspected.hasTile, true);
  assert.equal(inspected.placedOnTurn, 1);

  assert.equal(j(api.sortRack('ALPHABETICAL')).ok, true);

  const shifty = j(
    api.startMode(JSON.stringify({ gameMode: 'STANDARD', mode: 'PASS_AND_PLAY', preset: 'SHIFTY_BOARD', language: 'en', seed: 99 }))
  );
  assert.equal(shifty.state.modeFamily, 'STANDARD');
  assert.equal(shifty.state.shiftyEnabled, true);
  assert.ok(shifty.state.pendingShift);

  const torus = j(
    api.startMode(JSON.stringify({ gameMode: 'STANDARD', preset: 'TORUS_WRAP', language: 'es', seed: 7 }))
  );
  assert.equal(torus.state.modeFamily, 'STANDARD');
  assert.equal(torus.state.wrapH, true);
  assert.equal(torus.state.wrapV, true);
});

test('Daily Match & Duplicate Mode run natively in Wasm', () => {
  const daily = j(api.startMode(JSON.stringify({ gameMode: 'DAILY_MATCH', language: 'en', isoDate: '2026-05-10' })));
  assert.equal(daily.ok, true);
  assert.equal(daily.state.modeFamily, 'DAILY_MATCH');
  assert.equal(daily.state.dailyIsoDate, '2026-05-10');

  const dup = j(api.startMode(JSON.stringify({ gameMode: 'DUPLICATE', language: 'en', aiLevel: 5, seed: 101 })));
  assert.equal(dup.ok, true);
  assert.equal(dup.state.modeFamily, 'DUPLICATE');
  const hint = j(api.suggestHint(1000));
  assert.equal(hint.found, true);
  const round = j(api.applySeatAction(0, JSON.stringify({ type: 'PLAY', placements: hint.placements })));
  assert.equal(round.ok, true);
  assert.equal(round.state.duplicate.roundNumber, 2);
  assert.ok(round.state.duplicate.lastOutcome);
});

test('All 6 Special Modes (Territory, Draft, Bomb Squares, Co-op, King of the Hill, Theme Mode + Custom)', () => {
  for (const kind of ['TERRITORY', 'DRAFT', 'BOMB_SQUARES', 'COOP_CROSSWORD', 'KING_OF_THE_HILL']) {
    const res = j(api.startMode(JSON.stringify({ gameMode: kind, language: 'en', aiLevel: 4, seed: 55 })));
    assert.equal(res.ok, true, `Failed to start ${kind}: ${res.error}`);
    assert.equal(res.state.modeFamily, 'SPECIAL');
    assert.equal(res.state.special.kind, kind);

    const hint = j(api.suggestHint(800));
    if (hint.found) {
      const played = j(api.applySeatAction(0, JSON.stringify({ type: 'PLAY', placements: hint.placements })));
      assert.equal(played.ok, true, `Failed play in ${kind}: ${played.error}`);
      if (kind === 'DRAFT' && played.state.special.awaitingDraftPick) {
        const autoDraft = j(api.applySeatAction(0, JSON.stringify({ type: 'DRAFT_AUTO' })));
        assert.equal(autoDraft.ok, true);
      }
    }
  }

  // Co-op Gift action
  const coop = j(api.startMode(JSON.stringify({ gameMode: 'COOP_CROSSWORD', mode: 'PASS_AND_PLAY', language: 'en', coopTarget: 300, seed: 12 })));
  assert.equal(coop.ok, true);
  const giftTileId = coop.state.rack[0].id;
  const gifted = j(api.applySeatAction(0, JSON.stringify({ type: 'COOP_GIFT', tileId: giftTileId })));
  assert.equal(gifted.ok, true);
  assert.equal(gifted.state.special.giftedThisTurn, true);

  // Built-in Theme Mode & Custom Theme Word List
  const theme = j(api.startMode(JSON.stringify({ gameMode: 'THEME_MODE', themeCategory: 'FOODS', seed: 21 })));
  assert.equal(theme.ok, true);
  assert.equal(theme.state.special.themeCategory, 'FOODS');

  const customWords = 'APPLE,BANANA,CHERRY,MANGO,PEACH,GRAPE,LEMON,MELON,BERRY,GUAVA,OLIVE,PLUMS,PEARS,LIMES,PAPAYA,APRICOT';
  const customTheme = j(
    api.startMode(
      JSON.stringify({
        gameMode: 'THEME_MODE',
        customThemeName: 'Fruit Basket',
        customThemeWords: customWords,
        seed: 22
      })
    )
  );
  assert.equal(customTheme.ok, true);
  assert.equal(customTheme.state.special.customThemeName, 'Fruit Basket');
});

test('Item Mode: start, play opening move, step AI turn, and arm starter Tile Stacker', () => {
  const res = j(api.startMode(JSON.stringify({ gameMode: 'ITEM_MODE', language: 'en', boardSize: 11, aiLevel: 4, starterItemsOnly: true, seed: 77 })));
  assert.equal(res.ok, true);
  assert.equal(res.state.modeFamily, 'ITEM_MODE');
  assert.ok(res.state.itemMode.inventory.length >= 1, 'Players should start with at least 1 tactical item');

  const hint = j(api.suggestHint(900));
  assert.equal(hint.found, true);
  const played = j(api.applySeatAction(0, JSON.stringify({ type: 'PLAY', placements: hint.placements })));
  assert.equal(played.ok, true);
  assert.equal(played.state.activeIsAi, true);

  const ai = j(api.computeAiTurn(900));
  assert.equal(ai.ok, true);
  assert.equal(ai.state.activeIsAi, false);

  const starter = ai.state.itemMode.inventory.find((i) => i.type === 'OVERWRITE_TILE' && i.canUse);
  assert.ok(starter, 'Starter Tile Stacker should be usable once tiles are on the board');
  assert.equal(starter.name, 'Tile Stacker');
  assert.ok(starter.description && starter.description.length > 0);
  const used = j(api.applySeatAction(0, JSON.stringify({ type: 'USE_ITEM', instanceId: starter.instanceId, targetKind: 'NONE' })));
  assert.equal(used.ok, true, `Item activation failed: ${used.error}`);
  assert.equal(used.state.itemMode.overwriteArmed, true);
});

test('Free-for-All & Growing Board (Solo, Co-op, Competitive + Decay Tick)', () => {
  const ffa = j(api.startMode(JSON.stringify({ gameMode: 'FREE_FOR_ALL', language: 'en', playerCount: 3, aiLevel: 4, seed: 33 })));
  assert.equal(ffa.ok, true);
  assert.equal(ffa.state.simultaneousPlay, true);
  const hint = j(api.suggestHint(800));
  assert.equal(hint.found, true);
  const ffaPlay = j(api.applySeatAction(0, JSON.stringify({ type: 'PLAY', placements: hint.placements })));
  assert.equal(ffaPlay.ok, true);
  const ticked = j(api.tickSession(500));
  assert.equal(ticked.ok, true);

  const ffaGrow = j(api.startMode(JSON.stringify({ gameMode: 'FFA_GROWING', language: 'en', seed: 34 })));
  assert.equal(ffaGrow.ok, true);
  assert.equal(ffaGrow.state.ffa.growingBoard, true);

  for (const gm of ['GROWING_SOLO', 'GROWING_COOPERATIVE', 'GROWING_COMPETITIVE']) {
    const g = j(api.startMode(JSON.stringify({ gameMode: gm, language: 'en', hardModeDecay: true, seed: 44 })));
    assert.equal(g.ok, true, `Failed ${gm}: ${g.error}`);
    assert.equal(g.state.modeFamily, 'GROWING_BOARD');
    assert.equal(g.state.growing.hardModeDecay, true);
    assert.equal(g.state.growing.decayStyle, 'OUTER_RING');
    const decayTick = j(api.tickSession(1000));
    assert.equal(decayTick.ok, true);
  }

  // Growing Board Chase (center-outward decay)
  const chase = j(api.startMode(JSON.stringify({ gameMode: 'GROWING_SOLO', language: 'en', hardModeDecay: true, decayStyle: 'CHASE', seed: 45 })));
  assert.equal(chase.ok, true, `Failed Growing Chase: ${chase.error}`);
  assert.equal(chase.state.growing.hardModeDecay, true);
  assert.equal(chase.state.growing.decayStyle, 'CHASE');
  assert.equal(chase.state.growing.decayedCenterRadius, 0);
  assert.deepEqual(chase.state.growing.dangerRingCoords, [{ x: 2, y: 2 }]);
  let chaseDecayed = chase;
  const steps = Math.ceil(chase.state.growing.decaySeconds / 5);
  for (let i = 0; i < steps; i++) {
    chaseDecayed = j(api.tickSession(5000));
    assert.equal(chaseDecayed.ok, true);
  }
  assert.equal(chaseDecayed.state.growing.decayedCenterRadius, 1);
  assert.equal(chaseDecayed.state.growing.decayedCenterSize, 1);
  assert.equal(chaseDecayed.state.growing.lastDecay.isChase, true);
  assert.equal(chaseDecayed.state.growing.dangerRingCoords.length, 8);
  assert.equal(chaseDecayed.state.board.bonuses.some((b) => b.x === 2 && b.y === 2 && b.type === 'BLOCKED'), true);
});

test('Solo & Daily Challenges: Clear the Bag, Speed Blitz, Daily Puzzle, Board Clear, Bridge, Gridlock & Rack Trainer', () => {
  // Clear the Bag
  const cb = j(api.startMode(JSON.stringify({ gameMode: 'CLEAR_BAG', language: 'en', seed: 61 })));
  assert.equal(cb.ok, true);
  assert.equal(cb.state.modeFamily, 'CLEAR_BAG');
  const cbHint = j(api.suggestHint(800));
  assert.equal(cbHint.found, true);
  assert.equal(j(api.applySeatAction(0, JSON.stringify({ type: 'PLAY', placements: cbHint.placements }))).ok, true);

  // Speed Blitz
  const sb = j(api.startMode(JSON.stringify({ gameMode: 'SPEED_BLITZ', language: 'en', seed: 62 })));
  assert.equal(sb.ok, true);
  const beforeMs = sb.state.speedBlitz.remainingMillis;
  const sbTick = j(api.tickSession(1000));
  assert.ok(sbTick.state.speedBlitz.remainingMillis < beforeMs);
  assert.equal(j(api.applySeatAction(0, JSON.stringify({ type: 'BLITZ_DUMP' }))).ok, true);

  // Daily Puzzle
  const dp = j(api.startMode(JSON.stringify({ gameMode: 'DAILY_PUZZLE', language: 'en', isoDate: '2026-05-10' })));
  assert.equal(dp.ok, true);
  assert.ok(dp.state.dailyPuzzle.optimalScore > 0);
  const revealed = j(api.applySeatAction(0, JSON.stringify({ type: 'PUZZLE_REVEAL' })));
  assert.equal(revealed.ok, true);
  assert.equal(revealed.state.dailyPuzzle.revealed, true);
  assert.ok(revealed.state.board.ghostTiles.length > 0);

  // Daily Board Clear
  const bc = j(api.startMode(JSON.stringify({ gameMode: 'DAILY_BOARD_CLEAR', language: 'en', isoDate: '2026-05-10' })));
  assert.equal(bc.ok, true);
  assert.ok(bc.state.boardClear.initialTileCount > 0);
  assert.equal(j(api.applySeatAction(0, JSON.stringify({ type: 'FINISH' }))).ok, true);

  // Daily Word Bridge
  const br = j(api.startMode(JSON.stringify({ gameMode: 'DAILY_BRIDGE', language: 'en', isoDate: '2026-05-10' })));
  assert.equal(br.ok, true);
  assert.ok(br.state.bridge.northCoords.length > 0);
  assert.ok(br.state.bridge.southCoords.length > 0);

  // Daily Gridlock
  const gl = j(api.startMode(JSON.stringify({ gameMode: 'GRIDLOCK_SMALL', language: 'en', isoDate: '2026-05-10' })));
  assert.equal(gl.ok, true);
  assert.equal(gl.state.gridlock.size, 5);
  assert.equal(gl.state.gridlock.words.length, 0, 'Fresh Gridlock grid must start with zero words');
  const shifted = j(api.applySeatAction(0, JSON.stringify({ type: 'GRIDLOCK_SHIFT', axis: 'ROW', index: 0, delta: 1 })));
  assert.equal(shifted.ok, true);
  assert.equal(shifted.state.gridlock.shiftsUsed, 1);
  const undone = j(api.applySeatAction(0, JSON.stringify({ type: 'UNDO' })));
  assert.equal(undone.ok, true);
  assert.equal(undone.state.gridlock.shiftsUsed, 0);

  // Deterministically find a shifted state with >= 1 formed word and verify startX, startY, coords & spelled letters
  let glWithWords = null;
  outer: for (let idx = 0; idx < 5; idx++) {
    for (const axis of ['ROW', 'COLUMN']) {
      for (let steps = 1; steps <= 4; steps++) {
        const res = j(api.applySeatAction(0, JSON.stringify({ type: 'GRIDLOCK_SHIFT', axis, index: idx, delta: 1 })));
        if (res.ok && res.state.gridlock.words.length > 0) {
          glWithWords = res.state;
          break outer;
        }
      }
      j(api.applySeatAction(0, JSON.stringify({ type: 'RESET' })));
    }
  }
  assert.ok(glWithWords && glWithWords.gridlock.words.length > 0, 'Expected at least one shifted Gridlock state with formed words');
  const glTileMap = new Map(glWithWords.board.tiles.map((t) => [`${t.x},${t.y}`, t.symbol]));
  for (const w of glWithWords.gridlock.words) {
    assert.equal(typeof w.startX, 'number');
    assert.equal(typeof w.startY, 'number');
    assert.ok(Array.isArray(w.coords) && w.coords.length === w.length, 'Gridlock word should serialize all tile coords');
    assert.equal(w.coords[0].x, w.startX);
    assert.equal(w.coords[0].y, w.startY);
    const spelled = w.coords.map((c) => glTileMap.get(`${c.x},${c.y}`) || '').join('');
    assert.equal(spelled, w.word, 'Serialized Gridlock word coords must spell the exact word on the grid');
  }

  // Rack Practice (Rack, Hook, Leave, Deck)
  const rp = j(api.startMode(JSON.stringify({ gameMode: 'RACK_PRACTICE', language: 'en', subMode: 'RACK', seed: 88 })));
  assert.equal(rp.ok, true);
  assert.ok(rp.state.rackPractice.totalPossibleWords > 0);
  const rpRev = j(api.applySeatAction(0, JSON.stringify({ type: 'PRACTICE_REVEAL' })));
  assert.ok(rpRev.state.rackPractice.allValidWords.length > 0);

  const hook = j(api.applySeatAction(0, JSON.stringify({ type: 'PRACTICE_NEXT', subMode: 'HOOK' })));
  assert.equal(hook.ok, true);
  assert.ok(hook.state.rackPractice.hookDrill);

  const leave = j(api.applySeatAction(0, JSON.stringify({ type: 'PRACTICE_NEXT', subMode: 'LEAVE' })));
  assert.equal(leave.ok, true);
  assert.ok(leave.state.rackPractice.leaveQuiz.options.length >= 2);
  const answered = j(api.applySeatAction(0, JSON.stringify({ type: 'PRACTICE_LEAVE', optionIndex: 0 })));
  assert.equal(answered.ok, true);
  assert.equal(answered.state.rackPractice.leaveQuiz.chosenIndex, 0);

  const deck = j(api.applySeatAction(0, JSON.stringify({ type: 'PRACTICE_NEXT', subMode: 'DECK', deckKind: 'TWO_LETTER' })));
  assert.equal(deck.ok, true);
  assert.ok(deck.state.rackPractice.deckWords.length > 20);
});

test('Host-Authoritative Multiplayer: per-seat rack privacy, turn enforcement, and multiplayer.js relay flow', async () => {
  // In-memory mock relay hub matching signaling-server SignalEnvelope semantics
  const rooms = new Map();
  class MockWebSocket {
    constructor(url) {
      this.url = url;
      this.readyState = 1;
      this._room = null;
      this._peerId = null;
      queueMicrotask(() => {
        if (this.onopen) this.onopen();
      });
    }
    send(raw) {
      const env = JSON.parse(raw);
      if (env.type === 'create_room') {
        const code = 'TEST99';
        this._room = code;
        this._peerId = env.peerId;
        rooms.set(code, { hostId: env.peerId, peers: new Map([[env.peerId, this]]) });
        this._deliver({ type: 'room_created', room: code, peerId: env.peerId, hostId: env.peerId, hostToken: 'tok-1', peers: [env.peerId] });
      } else if (env.type === 'join_room') {
        const roomRec = rooms.get(env.room);
        if (!roomRec) {
          this._deliver({ type: 'error', error: 'room not found' });
          return;
        }
        const peersMap = roomRec.peers;
        this._room = env.room;
        this._peerId = env.peerId;
        const existing = Array.from(peersMap.keys());
        peersMap.set(env.peerId, this);
        this._deliver({ type: 'room_joined', room: env.room, peerId: env.peerId, hostId: roomRec.hostId, peers: [...existing, env.peerId] });
        for (const [pid, sock] of peersMap) {
          if (pid !== env.peerId) sock._deliver({ type: 'peer_joined', room: env.room, peerId: env.peerId });
        }
      } else if (env.type === 'relay') {
        const peersMap = rooms.get(env.room)?.peers;
        if (!peersMap) return;
        for (const [pid, sock] of peersMap) {
          if (pid === env.peerId) continue;
          if (env.target && pid !== env.target) continue;
          sock._deliver({ type: 'relay', room: env.room, peerId: env.peerId, target: env.target, payload: env.payload });
        }
      }
    }
    _deliver(obj) {
      queueMicrotask(() => {
        if (this.onmessage) this.onmessage({ data: JSON.stringify(obj) });
      });
    }
    close() {
      this.readyState = 3;
      if (this._room && rooms.has(this._room)) {
        rooms.get(this._room).peers.delete(this._peerId);
      }
    }
  }

  let hostState = null;
  let guestState = null;
  let guestError = null;
  const hostChats = [];
  const guestChats = [];

  const host = new CwMultiplayerManager({
    webSocketFactory: (url) => new MockWebSocket(url),
    enableEncryption: false,
    onHostStartMatch: async (fullConfig) => j(api.startMode(JSON.stringify({ ...fullConfig, seed: 500 }))),
    onHostGetSeatState: (seatIdx) => j(api.getStateForSeat(seatIdx)).state,
    onHostSeatAction: async (seatIdx, action) => j(api.applySeatAction(seatIdx, JSON.stringify(action))),
    onMatchStarted: ({ state }) => { hostState = state; },
    onStateSync: (state) => { hostState = state; },
    onChat: (c) => hostChats.push(c)
  });

  const guest = new CwMultiplayerManager({
    webSocketFactory: (url) => new MockWebSocket(url),
    enableEncryption: false,
    onMatchStarted: ({ state }) => { guestState = state; },
    onStateSync: (state) => { guestState = state; },
    onChat: (c) => guestChats.push(c),
    onError: (e) => { guestError = e; }
  });

  await host.hostRoom({
    displayName: 'Alice',
    matchConfig: { gameMode: 'STANDARD', preset: 'STANDARD', language: 'en' }
  });
  assert.equal(host.roomCode, 'TEST99');

  await guest.joinRoom({ roomCode: 'TEST99', displayName: 'Bob' });
  await new Promise((r) => setTimeout(r, 25));

  await guest.toggleReady();
  await new Promise((r) => setTimeout(r, 25));
  assert.equal(host.getLobbyView().seats.length, 2);

  await host.startMatch();
  await new Promise((r) => setTimeout(r, 30));

  assert.ok(hostState, 'Host should receive seat 0 state');
  assert.ok(guestState, 'Guest should receive seat 1 state');
  assert.equal(hostState.visibleRackSeat, 0);
  assert.equal(guestState.visibleRackSeat, 1);

  // Strict rack privacy: host seat 0 tile IDs and guest seat 1 tile IDs must be completely disjoint!
  const hostTileIds = new Set(hostState.rack.map((t) => t.id));
  const guestTileIds = new Set(guestState.rack.map((t) => t.id));
  assert.equal(hostTileIds.size, 7);
  assert.equal(guestTileIds.size, 7);
  for (const id of guestTileIds) {
    assert.equal(hostTileIds.has(id), false, 'Guest rack must never expose host tiles');
  }

  // Out-of-turn guest action must be rejected by host Wasm engine
  await guest.sendGuestAction({ type: 'PASS' });
  await new Promise((r) => setTimeout(r, 25));
  assert.ok(guestError, 'Out-of-turn guest pass should be rejected');

  // Host passes turn -> now seat 1 (Bob) is active -> guest pass succeeds!
  const hostPass = j(api.applySeatAction(0, JSON.stringify({ type: 'PASS' })));
  assert.equal(hostPass.ok, true);
  await host.broadcastAllSeatStates('Alice passed');
  await new Promise((r) => setTimeout(r, 25));
  assert.equal(guestState.activeSeatIndex, 1);

  await guest.sendGuestAction({ type: 'PASS' });
  await new Promise((r) => setTimeout(r, 25));
  assert.equal(hostState.activeSeatIndex, 0);
  assert.equal(hostState.turnNumber, 3);

  // Room chat relays cleanly
  await guest.sendChat('Good game!');
  await new Promise((r) => setTimeout(r, 20));
  assert.equal(hostChats.some((c) => c.sender === 'Bob' && c.text === 'Good game!'), true);

  host.leaveRoom();
  guest.leaveRoom();
});

test('Wasm bridge edge cases: getState, previewSeatMove, swapTiles, passTurn, resignMatch, blank tiles & error handling', () => {
  const started = j(
    api.startMode(
      JSON.stringify({
        gameMode: 'STANDARD',
        mode: 'PASS_AND_PLAY',
        playerCount: 2,
        preset: 'STANDARD',
        language: 'en',
        playerName: 'P1',
        seed: 12345
      })
    )
  );
  assert.equal(started.ok, true);

  // Direct getState matches active session
  const snap = j(api.getState());
  assert.equal(snap.ok, true);
  assert.equal(snap.state.turnNumber, 1);
  assert.equal(snap.state.rack.length, 7);

  // Out-of-bounds square inspection safely returns hasTile: false
  const oobInspect = j(api.inspectSquare(99, 99));
  assert.equal(oobInspect.ok, true);
  assert.equal(oobInspect.hasTile, false);

  // Empty preview returns valid: false without crashing
  const emptyPreview = j(api.previewSeatMove(0, '[]'));
  assert.equal(emptyPreview.ok, true);
  assert.equal(emptyPreview.valid, false);

  // Invalid single-tile placement off center star rejected cleanly
  const firstTile = snap.state.rack[0];
  const badPreview = j(
    api.previewSeatMove(0, JSON.stringify([{ tileId: firstTile.id, x: 0, y: 0 }]))
  );
  assert.equal(badPreview.ok, true);
  assert.equal(badPreview.valid, false);

  // Swap 2 tiles on seat 0 -> advances to seat 1 and refreshes seat 0 rack
  const swapIds = snap.state.rack.slice(0, 2).map((t) => t.id).join(',');
  const swapped = j(api.swapTiles(swapIds));
  assert.equal(swapped.ok, true, `swapTiles failed: ${swapped.error}`);
  assert.equal(swapped.state.activeSeatIndex, 1);
  assert.equal(swapped.state.turnNumber, 2);

  // Invalid swap with empty IDs fails cleanly
  const badSwap = j(api.swapTiles(''));
  assert.equal(badSwap.ok, false);

  // Seat 1 passes turn -> returns to seat 0
  const passed = j(api.passTurn());
  assert.equal(passed.ok, true);
  assert.equal(passed.state.activeSeatIndex, 0);
  assert.equal(passed.state.turnNumber, 3);

  // Resigning ends the match and blocks further plays
  const resigned = j(api.resignMatch());
  assert.equal(resigned.ok, true);
  assert.notEqual(resigned.state.status, 'IN_PROGRESS');
  const afterResign = j(api.passTurn());
  assert.equal(afterResign.ok, false);

  // Verify blank tile assignment works end-to-end when a blank tile is drawn
  let blankTested = false;
  for (let seed = 1; seed <= 80 && !blankTested; seed++) {
    const s = j(
      api.startMode(
        JSON.stringify({
          gameMode: 'STANDARD',
          mode: 'PASS_AND_PLAY',
          playerCount: 2,
          preset: 'STANDARD',
          language: 'en',
          seed
        })
      )
    );
    const blankTile = s.state.rack.find((t) => t.isBlank);
    const letterTile = s.state.rack.find((t) => !t.isBlank);
    if (!blankTile || !letterTile) continue;
    // Try every A-Z assignment paired with letterTile at center (7,7)-(8,7)
    for (const ch of 'AEIOURSTLN') {
      const placements = [
        { tileId: letterTile.id, x: 7, y: 7 },
        { tileId: blankTile.id, x: 8, y: 7, blank: ch }
      ];
      const prev = j(api.previewMove(JSON.stringify(placements)));
      if (prev.valid) {
        const playRes = j(api.playMove(JSON.stringify(placements)));
        assert.equal(playRes.ok, true);
        const inspectedBlank = j(api.inspectSquare(8, 7));
        assert.equal(inspectedBlank.hasTile, true);
        assert.equal(inspectedBlank.isBlank, true);
        assert.equal(inspectedBlank.symbol, ch);
        blankTested = true;
        break;
      }
    }
  }
  assert.equal(blankTested, true, 'Should find a seeded rack with a blank tile and validate blank placement');

  // Unknown mode falls back cleanly or fails without throwing into JS
  const unknown = j(api.startMode(JSON.stringify({ gameMode: 'NON_EXISTENT_MODE_XYZ', language: 'en' })));
  assert.equal(typeof unknown.ok, 'boolean');
});

function createMockRelayHub() {
  const rooms = new Map();
  const wireRelayLog = [];
  let roomSeq = 1;

  class MockRelayWebSocket {
    constructor(url) {
      this.url = url;
      this.readyState = 1;
      this._room = null;
      this._peerId = null;
      queueMicrotask(() => {
        if (this.onopen) this.onopen();
      });
    }
    send(raw) {
      const env = JSON.parse(raw);
      if (env.type === 'create_room') {
        const code = `ROOM${String(roomSeq++).padStart(2, '0')}`;
        this._room = code;
        this._peerId = env.peerId;
        rooms.set(code, { hostId: env.peerId, peers: new Map([[env.peerId, this]]) });
        this._deliver({ type: 'room_created', room: code, peerId: env.peerId, hostId: env.peerId, hostToken: 'tok-1', peers: [env.peerId] });
      } else if (env.type === 'join_room') {
        const roomRec = rooms.get(env.room);
        if (!roomRec) {
          this._deliver({ type: 'error', error: 'Room not found' });
          return;
        }
        const peersMap = roomRec.peers;
        this._room = env.room;
        this._peerId = env.peerId;
        const existing = Array.from(peersMap.keys());
        peersMap.set(env.peerId, this);
        this._deliver({ type: 'room_joined', room: env.room, peerId: env.peerId, hostId: roomRec.hostId, peers: [...existing, env.peerId] });
        for (const [pid, sock] of peersMap) {
          if (pid !== env.peerId) sock._deliver({ type: 'peer_joined', room: env.room, peerId: env.peerId });
        }
      } else if (env.type === 'relay') {
        wireRelayLog.push({ from: env.peerId, target: env.target, payload: env.payload });
        const peersMap = rooms.get(env.room)?.peers;
        if (!peersMap) return;
        for (const [pid, sock] of peersMap) {
          if (pid === env.peerId) continue;
          if (env.target && pid !== env.target) continue;
          sock._deliver({ type: 'relay', room: env.room, peerId: env.peerId, target: env.target, payload: env.payload });
        }
      }
    }
    _deliver(obj) {
      queueMicrotask(() => {
        if (this.onmessage) this.onmessage({ data: JSON.stringify(obj) });
      });
    }
    close() {
      this.readyState = 3;
      if (this._room && rooms.has(this._room)) {
        const peersMap = rooms.get(this._room).peers;
        peersMap.delete(this._peerId);
        for (const [, sock] of peersMap) {
          sock._deliver({ type: 'peer_left', room: this._room, peerId: this._peerId });
        }
      }
    }
  }

  return { MockRelayWebSocket, wireRelayLog };
}

test('Multiplayer E2E encryption (ECDH P-256 + AES-256-GCM): wire ciphertext, matching safety codes & encrypted play/chat/reactions', async () => {
  const { MockRelayWebSocket, wireRelayLog } = createMockRelayHub();

  let hostState = null;
  let guestState = null;
  const hostChats = [];
  const guestReactions = [];

  const host = new CwMultiplayerManager({
    webSocketFactory: (url) => new MockRelayWebSocket(url),
    enableEncryption: true,
    onHostStartMatch: async (fullConfig) => j(api.startMode(JSON.stringify({ ...fullConfig, seed: 707 }))),
    onHostGetSeatState: (seatIdx) => j(api.getStateForSeat(seatIdx)).state,
    onHostSeatAction: async (seatIdx, action) => j(api.applySeatAction(seatIdx, JSON.stringify(action))),
    onMatchStarted: ({ state }) => { hostState = state; },
    onStateSync: (state) => { hostState = state; },
    onChat: (c) => hostChats.push(c)
  });

  const guest = new CwMultiplayerManager({
    webSocketFactory: (url) => new MockRelayWebSocket(url),
    enableEncryption: true,
    onMatchStarted: ({ state }) => { guestState = state; },
    onStateSync: (state) => { guestState = state; },
    onReaction: (r) => guestReactions.push(r)
  });

  await host.hostRoom({
    displayName: 'HostEnc',
    matchConfig: { gameMode: 'STANDARD', preset: 'STANDARD', language: 'en' }
  });
  await guest.joinRoom({ roomCode: host.roomCode, displayName: 'GuestEnc' });
  await new Promise((r) => setTimeout(r, 80));

  // Verify E2E key exchange completed and safety codes match on both sides
  const hostLobby = host.getLobbyView();
  const guestLobby = guest.getLobbyView();
  assert.equal(hostLobby.encrypted, true, 'Host should establish E2E peer key');
  assert.equal(guestLobby.encrypted, true, 'Guest should establish E2E peer key');
  assert.ok(hostLobby.safetyCode && hostLobby.safetyCode.length >= 6);
  assert.equal(hostLobby.safetyCode, guestLobby.safetyCode, 'Host and guest safety codes must match');

  const logIndexBeforeMatch = wireRelayLog.length;
  await host.startMatch();
  await new Promise((r) => setTimeout(r, 60));

  assert.ok(hostState && guestState);
  assert.equal(guestState.visibleRackSeat, 1);

  const secretChat = 'SECRET_CIPHERTEXT_CHECK_42';
  await guest.sendChat(secretChat);
  await host.sendReaction('🔥', 'Nice play!');
  await new Promise((r) => setTimeout(r, 60));

  assert.equal(hostChats.some((c) => c.text === secretChat), true);
  assert.equal(guestReactions.some((r) => r.emoji === '🔥' && r.label === 'Nice play!'), true);

  // Every post-handshake relay packet must be AES-GCM encrypted with zero plaintext leakage
  const postHandshake = wireRelayLog.slice(logIndexBeforeMatch);
  assert.ok(postHandshake.length >= 3, 'Expected encrypted match_started, chat, and reaction frames');
  for (const frame of postHandshake) {
    assert.equal(frame.payload.cwEnc, 1, 'Expected encrypted envelope { cwEnc: 1 }');
    assert.equal(typeof frame.payload.iv, 'string');
    assert.equal(typeof frame.payload.ct, 'string');
    assert.equal(JSON.stringify(frame.payload).includes(secretChat), false, 'Plaintext chat leaked onto wire!');
    assert.equal(JSON.stringify(frame.payload).includes('match_started'), false, 'Plaintext kind leaked onto wire!');
  }

  host.leaveRoom();
  guest.leaveRoom();
});

test('Multiplayer 3-player room, AI fill clamping, reactions fan-out, kick, disconnect/resync, Free-for-All & invite URLs', async () => {
  const { MockRelayWebSocket } = createMockRelayHub();

  let hostState = null;
  let guest1State = null;
  let guest2State = null;
  const g1Reactions = [];
  const g2Reactions = [];
  let g2Error = null;

  const host = new CwMultiplayerManager({
    webSocketFactory: (url) => new MockRelayWebSocket(url),
    enableEncryption: false,
    onHostStartMatch: async (fullConfig) => j(api.startMode(JSON.stringify({ ...fullConfig, seed: 808 }))),
    onHostGetSeatState: (seatIdx) => j(api.getStateForSeat(seatIdx)).state,
    onHostSeatAction: async (seatIdx, action) => j(api.applySeatAction(seatIdx, JSON.stringify(action))),
    onMatchStarted: ({ state }) => { hostState = state; },
    onStateSync: (state) => { hostState = state; }
  });

  const guest1 = new CwMultiplayerManager({
    webSocketFactory: (url) => new MockRelayWebSocket(url),
    enableEncryption: false,
    onMatchStarted: ({ state }) => { guest1State = state; },
    onStateSync: (state) => { guest1State = state; },
    onReaction: (r) => g1Reactions.push(r)
  });

  const guest2 = new CwMultiplayerManager({
    webSocketFactory: (url) => new MockRelayWebSocket(url),
    enableEncryption: false,
    onMatchStarted: ({ state }) => { guest2State = state; },
    onStateSync: (state) => { guest2State = state; },
    onReaction: (r) => g2Reactions.push(r),
    onError: (e) => { g2Error = e; }
  });

  // Invalid room code rejected before connecting
  await assert.rejects(() => guest1.joinRoom({ roomCode: '!!', displayName: 'G1' }), /valid 6-character room code/i);

  // Host starts with default config; update to FREE_FOR_ALL and test AI fill clamping
  await host.hostRoom({
    displayName: 'Host3P',
    matchConfig: { gameMode: 'STANDARD', preset: 'STANDARD', language: 'en' }
  });
  assert.equal(host.getLobbyView().canStart, false, 'Cannot start with only 1 player');

  await guest1.joinRoom({ roomCode: host.roomCode, displayName: 'GuestOne' });
  await guest2.joinRoom({ roomCode: host.roomCode, displayName: 'GuestTwo' });
  await new Promise((r) => setTimeout(r, 40));

  // Request 5 AI bots -> clamped to 1 (since 3 humans already occupy seats 0..2, max 4 total)
  await host.setAiFillCount(5);
  await new Promise((r) => setTimeout(r, 25));
  assert.equal(host.getLobbyView().aiFillCount, 1);
  assert.equal(host.getLobbyView().seats.length, 4);

  // Kick GuestTwo from lobby
  await host.kickPeer(guest2.peerId);
  await new Promise((r) => setTimeout(r, 35));
  assert.match(String(g2Error), /removed from the lobby/i);
  assert.equal(host.getLobbyView().seats.filter((s) => s.kind === 'HUMAN').length, 2);

  // Re-join GuestTwo, clear AI bots, switch to FREE_FOR_ALL simultaneous mode
  g2Error = null;
  await guest2.joinRoom({ roomCode: host.roomCode, displayName: 'GuestTwoBack' });
  await host.setAiFillCount(0);
  await host.updateMatchConfig({ gameMode: 'FREE_FOR_ALL' });
  await new Promise((r) => setTimeout(r, 40));
  assert.equal(host.getLobbyView().seats.length, 3);
  assert.equal(host.getLobbyView().matchConfig.gameMode, 'FREE_FOR_ALL');

  // Reactions from GuestOne fan out to GuestTwo as well
  await guest1.sendReaction('👏', 'GG');
  await new Promise((r) => setTimeout(r, 30));
  assert.equal(g2Reactions.some((r) => r.sender === 'GuestOne' && r.emoji === '👏'), true);

  // Start 3-player FREE_FOR_ALL match and verify disjoint racks across all 3 seats
  await host.startMatch();
  await new Promise((r) => setTimeout(r, 40));
  assert.ok(hostState && guest1State && guest2State);
  assert.equal(hostState.simultaneousPlay, true);
  const allIds = [
    ...hostState.rack.map((t) => t.id),
    ...guest1State.rack.map((t) => t.id),
    ...guest2State.rack.map((t) => t.id)
  ];
  assert.equal(new Set(allIds).size, allIds.length, 'All 3 players must have disjoint racks');

  // Guest 1 requests manual resync and receives updated state
  const prevG1State = guest1State;
  guest1State = null;
  await guest1.sendRelay(guest1.hostPeerId, { kind: 'request_sync' });
  await new Promise((r) => setTimeout(r, 30));
  assert.ok(guest1State, 'Host should respond to request_sync with state_sync');
  assert.equal(guest1State.visibleRackSeat, prevG1State.visibleRackSeat);

  // Verify buildInviteUrl with Node fallback, baseHref, and custom relay URL
  assert.equal(
    host.buildInviteUrl(),
    `https://senorsunday.github.io/competitive-words/play/?room=${host.roomCode}`
  );
  assert.equal(
    host.buildInviteUrl('https://192.168.1.42:8080/wasm/'),
    `https://192.168.1.42:8080/wasm/?room=${host.roomCode}`
  );
  const prevWindow = globalThis.window;
  try {
    globalThis.window = {
      location: { href: 'https://senorsunday.github.io/competitive-words/' }
    };
    assert.equal(
      host.buildInviteUrl(),
      `https://senorsunday.github.io/competitive-words/?room=${host.roomCode}`
    );
    host.relayUrl = 'wss://custom.relay.example/ws';
    assert.equal(
      host.buildInviteUrl(),
      `https://senorsunday.github.io/competitive-words/?room=${host.roomCode}&relay=${encodeURIComponent('wss://custom.relay.example/ws')}`
    );
  } finally {
    if (prevWindow === undefined) delete globalThis.window;
    else globalThis.window = prevWindow;
  }

  // Host leaves room -> guest hears that the room is closed for good, not just cut off
  let g1Error = null;
  guest1.callbacks.onError = (e) => { g1Error = e; };
  host.leaveRoom();
  await new Promise((r) => setTimeout(r, 30));
  assert.match(String(g1Error), /host left, so this room is closed/i);

  guest1.leaveRoom();
  guest2.leaveRoom();
});

test('All 16 bundled Android lexicons load natively in Wasm, plus Bilingual EN+ES, Solitaire, Shifty shift & Rack Practice drills', () => {
  const catalog = j(api.init(2026));
  assert.equal(catalog.languages.length, 16);

  for (const lang of catalog.languages) {
    const lexPath = `app/src/main/assets/lexicons/${lang.lexiconFile}`;
    assert.equal(fs.existsSync(lexPath), true, `Missing bundled lexicon asset on disk: ${lexPath}`);
    const text = zlib.gunzipSync(fs.readFileSync(lexPath)).toString('utf8');
    const loaded = j(api.loadLexicon(lang.code, lang.displayName, text));
    assert.equal(loaded.ok, true, `Failed loading ${lang.code}: ${loaded.error}`);
    assert.equal(loaded.languageCode, lang.code);
    // Chinese characters are limited to the ones that have a tile.
    const minWords = lang.code.endsWith('-hanzi') ? 700 : 25_000;
    assert.ok(loaded.wordCount >= minWords, `Expected >=${minWords} words for ${lang.code}, got ${loaded.wordCount}`);
  }

  // Bilingual EN+ES preset (omit explicit language so both en & es load)
  const bilingual = j(
    api.startMode(JSON.stringify({ gameMode: 'STANDARD', preset: 'BILINGUAL_EN_ES', mode: 'PASS_AND_PLAY', seed: 111 }))
  );
  assert.equal(bilingual.ok, true, `Bilingual failed: ${bilingual.error}`);
  assert.equal(j(api.lookupWord('quartz')).valid, true);

  // Solo Solitaire (1 seat)
  const solitaire = j(
    api.startMode(JSON.stringify({ gameMode: 'STANDARD', mode: 'SOLO_SOLITAIRE', playerCount: 1, language: 'en', seed: 112 }))
  );
  assert.equal(solitaire.ok, true);
  assert.equal(solitaire.state.seats.length, 1);
  const solHint = j(api.suggestHint(800));
  assert.equal(solHint.found, true);
  const solPlay = j(api.playMove(JSON.stringify(solHint.placements)));
  assert.equal(solPlay.ok, true);
  assert.equal(solPlay.state.activeSeatIndex, 0);

  // Shifty Board: playing a real move advances shift state
  const shifty = j(
    api.startMode(JSON.stringify({ gameMode: 'STANDARD', mode: 'PASS_AND_PLAY', preset: 'SHIFTY_BOARD', language: 'en', seed: 113 }))
  );
  assert.equal(shifty.ok, true);
  const shiftyHint = j(api.suggestHint(800));
  assert.equal(shiftyHint.found, true);
  const shiftyPlay = j(api.playMove(JSON.stringify(shiftyHint.placements)));
  assert.equal(shiftyPlay.ok, true);
  assert.equal(shiftyPlay.state.turnNumber, 2);
  assert.ok(shiftyPlay.state.pendingShift);

  // Rack Practice: guess a real valid word + reject invalid guess + hook drill submission
  const rp = j(api.startMode(JSON.stringify({ gameMode: 'RACK_PRACTICE', language: 'en', subMode: 'RACK', seed: 114 })));
  assert.equal(rp.ok, true);
  const revealed = j(api.applySeatAction(0, JSON.stringify({ type: 'PRACTICE_REVEAL' })));
  const firstEntry = revealed.state.rackPractice.allValidWords[0];
  const validWord = typeof firstEntry === 'string' ? firstEntry : firstEntry?.word;
  assert.ok(validWord && validWord.length >= 2);

  // Restart with same seed so word is not yet revealed/guessed, then submit valid & invalid guesses
  const rp2 = j(api.startMode(JSON.stringify({ gameMode: 'RACK_PRACTICE', language: 'en', subMode: 'RACK', seed: 114 })));
  assert.equal(rp2.ok, true);
  const goodGuess = j(api.applySeatAction(0, JSON.stringify({ type: 'PRACTICE_GUESS', word: validWord })));
  assert.equal(goodGuess.ok, true);
  assert.equal(
    goodGuess.state.rackPractice.foundWords.some((w) => (typeof w === 'string' ? w : w.word) === validWord),
    true
  );

  const badGuess = j(api.applySeatAction(0, JSON.stringify({ type: 'PRACTICE_GUESS', word: 'ZZZZQQQ' })));
  assert.equal(badGuess.ok, false);

  const hook = j(api.applySeatAction(0, JSON.stringify({ type: 'PRACTICE_NEXT', subMode: 'HOOK' })));
  assert.equal(hook.ok, true);
  const hookSubmit = j(api.applySeatAction(0, JSON.stringify({ type: 'PRACTICE_HOOK', letters: 'S,E' })));
  assert.equal(hookSubmit.ok, true);
});

test('Multiplayer non-Standard modes: Item Mode & Growing Board host-guest plays and Free-for-All simultaneous guest play', async () => {
  const { MockRelayWebSocket } = createMockRelayHub();

  let hostState = null;
  let guestState = null;

  const host = new CwMultiplayerManager({
    webSocketFactory: (url) => new MockRelayWebSocket(url),
    enableEncryption: false,
    onHostStartMatch: async (fullConfig) => j(api.startMode(JSON.stringify({ ...fullConfig, seed: 909 }))),
    onHostGetSeatState: (seatIdx) => j(api.getStateForSeat(seatIdx)).state,
    onHostSeatAction: async (seatIdx, action) => j(api.applySeatAction(seatIdx, JSON.stringify(action))),
    onMatchStarted: ({ state }) => { hostState = state; },
    onStateSync: (state) => { hostState = state; }
  });

  const guest = new CwMultiplayerManager({
    webSocketFactory: (url) => new MockRelayWebSocket(url),
    enableEncryption: false,
    onMatchStarted: ({ state }) => { guestState = state; },
    onStateSync: (state) => { guestState = state; }
  });

  // 1. ITEM_MODE multiplayer: host plays opening move, guest plays & arms starter item
  await host.hostRoom({
    displayName: 'ItemHost',
    matchConfig: { gameMode: 'ITEM_MODE', language: 'en', boardSize: 11, starterItemsOnly: true }
  });
  await guest.joinRoom({ roomCode: host.roomCode, displayName: 'ItemGuest' });
  await new Promise((r) => setTimeout(r, 35));
  await host.startMatch();
  await new Promise((r) => setTimeout(r, 40));

  assert.equal(hostState.modeFamily, 'ITEM_MODE');
  assert.equal(guestState.modeFamily, 'ITEM_MODE');
  assert.equal(guestState.visibleRackSeat, 1);
  assert.ok(guestState.itemMode.inventory.length >= 1);

  const hostHint = j(api.suggestHint(800));
  assert.equal(hostHint.found, true);
  assert.equal(j(api.applySeatAction(0, JSON.stringify({ type: 'PLAY', placements: hostHint.placements }))).ok, true);
  await host.broadcastAllSeatStates('Host played');
  await new Promise((r) => setTimeout(r, 35));
  assert.equal(guestState.activeSeatIndex, 1);

  const guestStarter = guestState.itemMode.inventory.find((i) => i.type === 'OVERWRITE_TILE' && i.canUse);
  assert.ok(guestStarter, 'Guest starter Tile Stacker should be usable after host opening play');
  await guest.sendGuestAction({ type: 'USE_ITEM', instanceId: guestStarter.instanceId, targetKind: 'NONE' });
  await new Promise((r) => setTimeout(r, 35));
  assert.equal(guestState.itemMode.overwriteArmed, true);

  // Guest passes turn -> returns to host
  await guest.sendGuestAction({ type: 'PASS' });
  await new Promise((r) => setTimeout(r, 35));
  assert.equal(hostState.activeSeatIndex, 0);

  host.leaveRoom();
  guest.leaveRoom();

  // 2. GROWING_COMPETITIVE multiplayer
  hostState = null;
  guestState = null;
  await host.hostRoom({
    displayName: 'GrowHost',
    matchConfig: { gameMode: 'GROWING_COMPETITIVE', language: 'en' }
  });
  await guest.joinRoom({ roomCode: host.roomCode, displayName: 'GrowGuest' });
  await new Promise((r) => setTimeout(r, 35));
  await host.startMatch();
  await new Promise((r) => setTimeout(r, 40));
  assert.equal(hostState.modeFamily, 'GROWING_BOARD');
  assert.equal(guestState.modeFamily, 'GROWING_BOARD');
  assert.equal(guestState.visibleRackSeat, 1);

  host.leaveRoom();
  guest.leaveRoom();

  // 3. FREE_FOR_ALL simultaneous guest play (guest plays before host makes any move)
  hostState = null;
  guestState = null;
  await host.hostRoom({
    displayName: 'FfaHost',
    matchConfig: { gameMode: 'FREE_FOR_ALL', language: 'en' }
  });
  await guest.joinRoom({ roomCode: host.roomCode, displayName: 'FfaGuest' });
  await new Promise((r) => setTimeout(r, 35));
  await host.startMatch();
  await new Promise((r) => setTimeout(r, 40));
  assert.equal(guestState.simultaneousPlay, true);

  // Find a valid 2-letter opening play from guest's rack at board center
  const centerX = Math.floor(guestState.board.width / 2);
  const centerY = Math.floor(guestState.board.height / 2);
  let guestMove = null;
  const rack = guestState.rack.filter((t) => !t.isBlank);
  outer: for (let a = 0; a < rack.length; a++) {
    for (let b = 0; b < rack.length; b++) {
      if (a === b) continue;
      const cand = [
        { tileId: rack[a].id, x: centerX, y: centerY },
        { tileId: rack[b].id, x: centerX + 1, y: centerY }
      ];
      const prev = j(api.previewSeatMove(1, JSON.stringify(cand)));
      if (prev.valid) {
        guestMove = cand;
        break outer;
      }
    }
  }
  assert.ok(guestMove, 'Should find a valid opening 2-letter play for FFA guest');
  await guest.sendGuestAction({ type: 'PLAY', placements: guestMove });
  await new Promise((r) => setTimeout(r, 40));
  assert.ok(hostState.seats[1].score > 0, 'Host should see FFA guest score increase immediately');
  assert.ok(guestState.seats[1].score > 0, 'Guest should see their own FFA score increase immediately');

  host.leaveRoom();
  guest.leaveRoom();
});

test('Multiplayer security & resilience: AES-GCM tamper drop, encrypted rejection, chat limits, in-match disconnect & WS error', async () => {
  const { MockRelayWebSocket } = createMockRelayHub();

  let guestError = null;
  const hostChats = [];

  const host = new CwMultiplayerManager({
    webSocketFactory: (url) => new MockRelayWebSocket(url),
    enableEncryption: true,
    onHostStartMatch: async (fullConfig) => j(api.startMode(JSON.stringify({ ...fullConfig, seed: 950 }))),
    onHostGetSeatState: (seatIdx) => j(api.getStateForSeat(seatIdx)).state,
    onHostSeatAction: async (seatIdx, action) => j(api.applySeatAction(seatIdx, JSON.stringify(action))),
    onChat: (c) => hostChats.push(c)
  });

  const guest = new CwMultiplayerManager({
    webSocketFactory: (url) => new MockRelayWebSocket(url),
    enableEncryption: true,
    onError: (e) => { guestError = e; }
  });

  await host.hostRoom({
    displayName: 'SecHost',
    matchConfig: { gameMode: 'STANDARD', preset: 'STANDARD', language: 'en' }
  });
  await guest.joinRoom({ roomCode: host.roomCode, displayName: 'SecGuest' });
  await new Promise((r) => setTimeout(r, 80));
  await host.startMatch();
  await new Promise((r) => setTimeout(r, 60));

  // 1. Encrypted out-of-turn guest action -> encrypted action_rejected -> guest onError called
  await guest.sendGuestAction({ type: 'PASS' });
  await new Promise((r) => setTimeout(r, 50));
  assert.ok(guestError, 'Encrypted out-of-turn move must trigger onError on guest');

  // 2. Tampered AES-GCM ciphertext injected onto relay MUST be dropped silently (never crashes or applies)
  const chatCountBefore = hostChats.length;
  const tamperedPayload = {
    cwEnc: 1,
    iv: Buffer.from(new Uint8Array(12).fill(7)).toString('base64'),
    ct: Buffer.from('THIS_IS_FORGED_CIPHERTEXT_PAYLOAD_0000').toString('base64')
  };
  host.ws.onmessage({
    data: JSON.stringify({
      type: 'relay',
      room: host.roomCode,
      peerId: guest.peerId,
      target: host.peerId,
      payload: tamperedPayload
    })
  });
  await new Promise((r) => setTimeout(r, 30));
  assert.equal(hostChats.length, chatCountBefore, 'Forged ciphertext must not trigger chat handler');

  // 3. Chat sanitization: whitespace-only ignored, >200 chars truncated to 200
  await guest.sendChat('     ');
  await new Promise((r) => setTimeout(r, 25));
  assert.equal(hostChats.length, chatCountBefore, 'Whitespace-only chat must be ignored');

  const longMsg = 'A'.repeat(350);
  await guest.sendChat(longMsg);
  await new Promise((r) => setTimeout(r, 50));
  const receivedLong = hostChats[hostChats.length - 1];
  assert.ok(receivedLong);
  assert.equal(receivedLong.text.length, 200, 'Overlong chat message must be truncated to 200 chars');

  // 4. In-match guest disconnect keeps host match running and marks seat disconnected (does not delete seat)
  guest.ws.close();
  await new Promise((r) => setTimeout(r, 40));
  assert.equal(host.status, 'IN_MATCH');
  assert.equal(host.matchSeats.length, 2, 'In-match disconnect must preserve match seats for reconnect');
  const guestPeerRecord = host.humanPeers.find((p) => p.peerId === guest.peerId);
  assert.ok(guestPeerRecord);
  assert.equal(guestPeerRecord.connected, false);

  host.leaveRoom();
  guest.leaveRoom();

  // 5. WebSocket connection failure rejects hostRoom cleanly instead of hanging
  class FailingWebSocket {
    constructor() {
      this.readyState = 3;
      queueMicrotask(() => {
        if (this.onerror) this.onerror(new Error('ECONNREFUSED'));
      });
    }
    close() {}
  }
  const failingHost = new CwMultiplayerManager({
    webSocketFactory: () => new FailingWebSocket(),
    enableEncryption: false
  });
  await assert.rejects(
    () => failingHost.hostRoom({ displayName: 'Fail', matchConfig: { gameMode: 'STANDARD' } }),
    /Connection failed/i
  );
});

test('PR #3 engine regressions: U+FE0F Mn stripping, empty lexicon rejection, Bilingual EN+ES + NIÑO lookup, strict JSON/placements, Torus rank agreement, and Shifty tile-ID highlight', () => {
  api.init(2026);

  // Reload English & Spanish bundled lexicons to start from clean baseline
  const enRes = j(api.loadLexicon('en', 'English', englishLexText));
  const esRes = j(api.loadLexicon('es', 'Spanish', spanishLexText));
  assert.equal(enRes.ok, true);
  assert.equal(esRes.ok, true);

  // #5: Empty / invalid custom dictionary must be rejected and preserve active English lexicon
  const emptyImport = j(api.loadLexicon('en', 'empty.txt', '   \n# comment\nA\n'));
  assert.equal(emptyImport.ok, false, 'Empty lexicon import must fail');
  assert.match(emptyImport.error, /no valid words/i);

  // #4: U+FE0F (Variation Selector-16, Unicode Mn) must be stripped during normalization
  const mnLookup = j(api.lookupWord('quartz\uFE0F'));
  assert.equal(mnLookup.ok, true);
  assert.equal(mnLookup.valid, true, 'Word with U+FE0F variation selector should normalize and match');
  assert.equal(mnLookup.word, 'QUARTZ');

  // #6 & #8: BILINGUAL_EN_ES preserves both EN and ES even when explicit language:"en" is sent,
  // and lookupWord normalizes across all active languages (e.g. Spanish NIÑO).
  const biStart = j(
    api.startMode(JSON.stringify({
      gameMode: 'STANDARD',
      preset: 'BILINGUAL_EN_ES',
      language: 'en',
      mode: 'PASS_AND_PLAY',
      seed: 4242
    }))
  );
  assert.equal(biStart.ok, true, `BILINGUAL_EN_ES failed: ${biStart.error}`);
  assert.ok(
    biStart.state.dictionaryWordCount > enRes.wordCount,
    'Bilingual EN+ES dictionary must include both English and Spanish words'
  );
  const enWord = j(api.lookupWord('quartz'));
  assert.equal(enWord.valid, true);
  const esTildeWord = j(api.lookupWord('niño'));
  assert.equal(esTildeWord.ok, true);
  assert.equal(esTildeWord.valid, true, 'Spanish word with Ñ must match in Bilingual EN+ES match');
  assert.equal(esTildeWord.word, 'NIÑO');

  // #12: Strict JSON validation rejects truncated/malformed objects in startMode and applySeatAction
  for (const badJson of ['{', '{"gameMode":', '{"gameMode":"STANDARD"', '{} trailing', '[]', '']) {
    const startBad = j(api.startMode(badJson));
    assert.equal(startBad.ok, false, `startMode should reject malformed JSON: ${badJson}`);
    const actBad = j(api.applySeatAction(0, badJson));
    assert.equal(actBad.ok, false, `applySeatAction should reject malformed JSON: ${badJson}`);
  }

  // #13: Strict placement validation rejects truncated arrays or entries missing x/y/tileId
  const stdStart = j(
    api.startMode(JSON.stringify({ gameMode: 'STANDARD', preset: 'STANDARD', language: 'en', mode: 'PASS_AND_PLAY', seed: 505 }))
  );
  assert.equal(stdStart.ok, true);
  const firstTileId = stdStart.state.rack[0].id;
  for (const badPlacements of [
    '[{"x":7}]',
    `[{"x":7,"y":7,"tileId":${firstTileId}},{"x":8,"y":7}]`,
    '[{"x":7,"y":7,"tileId":1',
    '[{"x":7,"y":7,"tileId":"NaN"}]',
    'not-json'
  ]) {
    const prevBad = j(api.previewMove(badPlacements));
    assert.equal(prevBad.ok, false, `previewMove should reject malformed placements: ${badPlacements}`);
    const playBad = j(api.playMove(badPlacements));
    assert.equal(playBad.ok, false, `playMove should reject malformed placements: ${badPlacements}`);
  }

  // #7: Torus wrapped-loop preview/play picks the most familiar rotation (lowest wordRank), matching AI/Coach
  const torusProbe = j(
    api.startMode(JSON.stringify({
      gameMode: 'STANDARD',
      preset: 'STANDARD',
      language: 'en',
      mode: 'PASS_AND_PLAY',
      boardSize: 5,
      wrapH: true,
      wrapV: true,
      seed: 1
    }))
  );
  assert.equal(torusProbe.ok, true);
  const nonBlankRack = torusProbe.state.rack.filter((t) => !t.isBlank).slice(0, 5);
  if (nonBlankRack.length === 5) {
    const rot0 = nonBlankRack.map((t) => t.symbol).join('');
    const rot2 = rot0.slice(2) + rot0.slice(0, 2);
    if (rot0 !== rot2) {
      const rankLex = `${rot2}\t1\n${rot0}\t500\n`;
      assert.equal(j(api.loadLexicon('en', 'cyclic-rank', rankLex)).ok, true);
      const torusMatch = j(
        api.startMode(JSON.stringify({
          gameMode: 'STANDARD',
          preset: 'STANDARD',
          language: 'en',
          mode: 'PASS_AND_PLAY',
          boardSize: 5,
          wrapH: true,
          wrapV: true,
          seed: 1
        }))
      );
      assert.equal(torusMatch.ok, true);
      const placements = torusMatch.state.rack.filter((t) => !t.isBlank).slice(0, 5).map((t, idx) => ({
        x: idx,
        y: 2,
        tileId: t.id
      }));
      const prev = j(api.previewMove(JSON.stringify(placements)));
      assert.equal(prev.ok, true);
      assert.equal(prev.valid, true);
      assert.equal(prev.words[0].word, rot2, 'Wrapped Torus preview should prefer the most familiar rotation (lowest wordRank)');
      const played = j(api.playMove(JSON.stringify(placements)));
      assert.equal(played.ok, true);
      assert.equal(played.state.history[0].words[0].word, rot2, 'Wrapped Torus play should commit the same rotation');
    }
  }

  // Restore full English lexicon for Shifty board test
  assert.equal(j(api.loadLexicon('en', 'English', englishLexText)).ok, true);

  // #11: Shifty board last-turn highlight tracks shifted tiles by tileId even after a shift executes
  const shiftyStart = j(
    api.startMode(JSON.stringify({
      gameMode: 'STANDARD',
      preset: 'SHIFTY_BOARD',
      language: 'en',
      mode: 'PASS_AND_PLAY',
      seed: 113
    }))
  );
  assert.equal(shiftyStart.ok, true);
  let curState = shiftyStart.state;
  let observedShiftedHighlight = false;
  for (let step = 0; step < 8 && curState.status === 'IN_PROGRESS'; step++) {
    const pendingBefore = curState.pendingShift;
    const hint = j(api.suggestHint(600));
    if (!hint.found) {
      const p = j(api.passTurn());
      assert.equal(p.ok, true);
      curState = p.state;
      assert.equal(curState.board.tiles.some((t) => t.isLastTurn), false, 'No tiles should have isLastTurn after PASS');
      continue;
    }
    const playedIds = new Set(hint.placements.map((p) => p.tileId));
    const played = j(api.playMove(JSON.stringify(hint.placements)));
    assert.equal(played.ok, true);
    curState = played.state;
    const highlightedIds = new Set(curState.board.tiles.filter((t) => t.isLastTurn).map((t) => t.tileId));
    for (const tid of playedIds) {
      assert.equal(highlightedIds.has(tid), true, `Placed tile ${tid} must remain highlighted via isLastTurn`);
    }
    assert.equal(highlightedIds.size, playedIds.size, 'Only tiles from the last turn should have isLastTurn=true');
    if (pendingBefore && pendingBefore.turnsUntil === 1) {
      observedShiftedHighlight = true;
      break;
    }
  }
  assert.equal(observedShiftedHighlight, true, 'Expected to execute at least one Shifty shift turn and verify tile-ID highlight');
});

test('PR #3 batch 2 WASM engine regressions: seat validation, Duplicate bag dedup, strict swap/seats, FFA tile conservation, sub-second decay, endReason, lookupWordInLanguage', () => {
  api.init(2026);
  assert.equal(j(api.loadLexicon('en', 'English', englishLexText)).ok, true);
  assert.equal(j(api.loadLexicon('es', 'Spanish', spanishLexText)).ok, true);

  // [42] lookupWordInLanguage queries any loaded language independently of active match
  assert.equal(j(api.lookupWordInLanguage('niño', 'es')).valid, true);
  assert.equal(j(api.lookupWordInLanguage('quartz', 'en')).valid, true);

  // [5] Duplicate bag tracker does not overcount shared rack tiles
  const dup = j(api.startMode(JSON.stringify({ gameMode: 'DUPLICATE', language: 'en', aiLevel: 5, seed: 301 })));
  assert.equal(dup.ok, true);
  const dupBag = j(api.getBagTrackerForSeat(0));
  assert.equal(dupBag.ok, true);
  assert.equal(dupBag.totalUnseen, dup.state.remainingBagCount, 'Duplicate unseen tiles must equal remainingBagCount without duplicating shared rack');

  // [6] & [15] getBagTrackerForSeat and getStateForSeat validate seatIndex bounds
  const std = j(api.startMode(JSON.stringify({ gameMode: 'STANDARD', mode: 'PASS_AND_PLAY', playerCount: 2, language: 'en', seed: 302 })));
  assert.equal(std.ok, true);
  assert.equal(j(api.getStateForSeat(0)).ok, true);
  assert.equal(j(api.getStateForSeat(1)).ok, true);
  assert.equal(j(api.getStateForSeat(-1)).ok, false);
  assert.equal(j(api.getStateForSeat(5)).ok, false);
  assert.equal(j(api.getBagTrackerForSeat(1)).ok, true);
  assert.equal(j(api.getBagTrackerForSeat(99)).ok, false);

  // [8] & [11] Strict swap tileIds parsing and atomic rejection
  assert.equal(j(api.swapTiles('1,abc')).ok, false);
  assert.equal(j(api.applySeatAction(0, JSON.stringify({ type: 'SWAP', tileIds: [std.state.rack[0].id, 'bad'] }))).ok, false);
  const bagBeforeBadSwap = std.state.remainingBagCount;
  const dupIdSwap = j(api.applySeatAction(0, JSON.stringify({ type: 'SWAP', tileIds: [std.state.rack[0].id, 999999] })));
  assert.equal(dupIdSwap.ok, false);
  assert.equal(j(api.getState()).state.remainingBagCount, bagBeforeBadSwap, 'Failed swap must not mutate tile bag');

  // [9] Invalid explicit seats array is rejected instead of silently defaulting
  const badSeats = j(api.startMode(JSON.stringify({ gameMode: 'STANDARD', language: 'en', seats: 'not-an-array' })));
  assert.equal(badSeats.ok, false);

  // [10] Mixed 2+ Human + AI Free-for-All conserves total tile count identically to all-human FFA
  const ffaAllHuman = j(api.startMode(JSON.stringify({
    gameMode: 'FREE_FOR_ALL',
    language: 'en',
    seed: 303,
    seats: [
      { playerId: 'h1', displayName: 'Host', kind: 'HUMAN' },
      { playerId: 'h2', displayName: 'Guest', kind: 'HUMAN' },
      { playerId: 'h3', displayName: 'Guest 2', kind: 'HUMAN' }
    ]
  })));
  assert.equal(ffaAllHuman.ok, true);
  const ffaBaselineTotal =
    j(api.getStateForSeat(0)).state.remainingBagCount +
    j(api.getStateForSeat(0)).state.rack.length +
    j(api.getStateForSeat(1)).state.rack.length +
    j(api.getStateForSeat(2)).state.rack.length;

  const ffaMixed = j(api.startMode(JSON.stringify({
    gameMode: 'FREE_FOR_ALL',
    language: 'en',
    seed: 303,
    seats: [
      { playerId: 'h1', displayName: 'Host', kind: 'HUMAN' },
      { playerId: 'h2', displayName: 'Guest', kind: 'HUMAN' },
      { playerId: 'b1', displayName: 'Bot', kind: 'AI', aiTier: 4 }
    ]
  })));
  assert.equal(ffaMixed.ok, true);
  const ffaSeat0 = j(api.getStateForSeat(0)).state;
  const ffaSeat1 = j(api.getStateForSeat(1)).state;
  const ffaSeat2 = j(api.getStateForSeat(2)).state;
  assert.equal(
    ffaSeat0.remainingBagCount + ffaSeat0.rack.length + ffaSeat1.rack.length + ffaSeat2.rack.length,
    ffaBaselineTotal,
    'Mixed 2+ human + AI FFA must conserve all tiles from the starting bag'
  );

  // [12] Special DRAFT_PICK rejects invalid/unchanged draft pick
  const draft = j(api.startMode(JSON.stringify({ gameMode: 'DRAFT', language: 'en', seed: 304 })));
  assert.equal(draft.ok, true);
  const badDraft = j(api.applySeatAction(0, JSON.stringify({ type: 'DRAFT_PICK', tileId: 999999 })));
  assert.equal(badDraft.ok, false);

  // [7], [14] & [17] Growing Board: turnHistory inspection, sub-second decay accumulation, and player-ended endReason
  const gb = j(api.startMode(JSON.stringify({ gameMode: 'GROWING_SOLO', language: 'en', hardModeDecay: true, decayStyle: 'CHASE', seed: 305 })));
  assert.equal(gb.ok, true);
  const gbHint = j(api.suggestHint(800));
  if (gbHint.found) {
    const gbPlayed = j(api.applySeatAction(0, JSON.stringify({ type: 'PLAY', placements: gbHint.placements })));
    assert.equal(gbPlayed.ok, true);
    const placedTile = gbPlayed.state.board.tiles[0];
    assert.ok(placedTile, 'Expected at least one placed tile on Growing Board');
    const insp = j(api.inspectSquare(placedTile.x, placedTile.y));
    assert.equal(insp.hasTile, true);
    assert.equal(insp.placedOnTurn, 1, 'Growing Board inspectSquare must report placedOnTurn from turnHistory');
  }
  const decaySec = j(api.getState()).state.growing.decaySeconds;
  const subSteps = Math.ceil((decaySec * 1000) / 500) + 1;
  let lastTick = null;
  for (let i = 0; i < subSteps; i++) {
    lastTick = j(api.tickSession(500));
    assert.equal(lastTick.ok, true);
  }
  assert.ok(lastTick.state.growing.decayedCenterRadius >= 1, '500ms ticks must accumulate and trigger Growing Board decay');
  const gbFinished = j(api.applySeatAction(0, JSON.stringify({ type: 'FINISH' })));
  assert.equal(gbFinished.ok, true);
  assert.match(gbFinished.state.endReason, /ended(?: early)? by player/i);

  // [17] Speed Blitz FINISH reports ended by player (not time expired)
  const blitz = j(api.startMode(JSON.stringify({ gameMode: 'SPEED_BLITZ', language: 'en', seed: 306 })));
  assert.equal(blitz.ok, true);
  const blitzFin = j(api.applySeatAction(0, JSON.stringify({ type: 'FINISH' })));
  assert.equal(blitzFin.ok, true);
  assert.match(blitzFin.state.endReason, /ended(?: early)? by player/i);
});

test('PR #3 batch 2 multiplayer hardening: hostId authZ, mixed E2E fail-closed, and cancelled connect settlement', async () => {
  const { MockRelayWebSocket } = createMockRelayHub();

  let g2State = null;
  let g2Error = null;
  const host = new CwMultiplayerManager({
    webSocketFactory: (url) => new MockRelayWebSocket(url),
    enableEncryption: true,
    onHostStartMatch: async (fullConfig) => j(api.startMode(JSON.stringify({ ...fullConfig, seed: 955 }))),
    onHostGetSeatState: (seatIdx) => j(api.getStateForSeat(seatIdx)).state,
    onHostSeatAction: async (seatIdx, action) => j(api.applySeatAction(seatIdx, JSON.stringify(action)))
  });
  const g1 = new CwMultiplayerManager({
    webSocketFactory: (url) => new MockRelayWebSocket(url),
    enableEncryption: true
  });
  const g2 = new CwMultiplayerManager({
    webSocketFactory: (url) => new MockRelayWebSocket(url),
    enableEncryption: false, // unencrypted second guest to test mixed encryption status!
    onStateSync: (s) => { g2State = s; },
    onError: (e) => { g2Error = e; }
  });

  await host.hostRoom({ displayName: 'AuthHost', matchConfig: { gameMode: 'STANDARD', language: 'en' } });
  await g1.joinRoom({ roomCode: host.roomCode, displayName: 'EncGuest' });
  await g2.joinRoom({ roomCode: host.roomCode, displayName: 'PlainGuest' });
  await new Promise((r) => setTimeout(r, 80));

  // [44] Guest 2 bound to authoritative hostPeerId (not Guest 1)
  assert.equal(g2.hostPeerId, host.peerId);

  // [45] Spoofed host-only messages from Guest 1 to Guest 2 must be ignored
  await g1.sendRelay(g2.peerId, { kind: 'kicked' }, false);
  await g1.sendRelay(g2.peerId, { kind: 'state_sync', state: { spoofed: true } }, false);
  await g1.sendRelay(g2.peerId, { kind: 'host_welcome', hostPeerId: g1.peerId, hostName: 'FakeHost' }, false);
  await new Promise((r) => setTimeout(r, 40));
  assert.equal(g2.hostPeerId, host.peerId, 'Non-host peer must never overwrite hostPeerId');
  assert.equal(g2State, null, 'Spoofed state_sync from non-host peer must be ignored');
  assert.equal(g2Error, null, 'Spoofed kicked from non-host peer must be ignored');

  // [46] Mixed encryption status: g1 encrypted, g2 unencrypted -> host reports encryptionStatus:'mixed', encrypted:false
  const mixedLobby = host.getLobbyView();
  assert.equal(mixedLobby.encrypted, false);
  assert.equal(mixedLobby.encryptionStatus, 'mixed');

  // [46] Fail closed: corrupting AES key for protected peer g1 must refuse plaintext fallback and return false
  let hostEncErr = null;
  host.callbacks.onError = (e) => { hostEncErr = e; };
  host.peerKeys.delete(g1.peerId); // g1 remains in protectedPeers
  const sentPlain = await host.sendRelay(g1.peerId, { kind: 'chat', text: 'must-not-leak' });
  assert.equal(sentPlain, false, 'Must fail closed rather than falling back to plaintext for protected peer');
  assert.match(String(hostEncErr), /encryption/i);

  host.leaveRoom();
  g1.leaveRoom();
  g2.leaveRoom();

  // [44] Reject 3-peer room_joined missing explicit hostId rather than guessing
  class AmbiguousRelaySocket {
    constructor() {
      this.readyState = 1;
      queueMicrotask(() => { if (this.onopen) this.onopen(); });
    }
    send(raw) {
      const env = JSON.parse(raw);
      if (env.type === 'join_room') {
        queueMicrotask(() => {
          if (this.onmessage) {
            this.onmessage({
              data: JSON.stringify({
                type: 'room_joined',
                room: env.room,
                peerId: env.peerId,
                peers: ['peer-a', 'peer-b', env.peerId]
              })
            });
          }
        });
      }
    }
    close() { this.readyState = 3; }
  }
  const ambGuest = new CwMultiplayerManager({
    webSocketFactory: () => new AmbiguousRelaySocket(),
    enableEncryption: false
  });
  await assert.rejects(
    () => ambGuest.joinRoom({ roomCode: 'ABCDEF', displayName: 'Ambig' }),
    /did not identify the room host/i
  );

  // [47] Hanging WebSocket cancelled by leaveRoom settles promise immediately instead of hanging
  class NeverOpensSocket {
    constructor() { this.readyState = 0; }
    send() {}
    close() { this.readyState = 3; }
  }
  const cancellingMgr = new CwMultiplayerManager({
    webSocketFactory: () => new NeverOpensSocket(),
    enableEncryption: false
  });
  const pendingJoin = cancellingMgr.joinRoom({ roomCode: 'ABCDEF', displayName: 'CancelMe' });
  await new Promise((r) => setTimeout(r, 10));
  cancellingMgr.leaveRoom(true);
  await assert.rejects(() => pendingJoin, /cancelled/i);
});

test('Ruleset & Custom Board Studio: previewBonusLayout, ASCII import/export round-trip, and playing custom ruleset & board', () => {
  // 1. Preview scaled and geometric layouts
  const scaledPrev = j(
    api.previewBonusLayout(
      JSON.stringify({ width: 9, height: 9, bonusKind: 'SCALED_CLASSIC', wrapH: true, wrapV: false, language: 'en' })
    )
  );
  assert.equal(scaledPrev.ok, true);
  assert.equal(scaledPrev.width, 9);
  assert.equal(scaledPrev.height, 9);
  assert.ok(scaledPrev.bonuses.length > 0);
  assert.equal(scaledPrev.startZone.length, 1);
  assert.deepEqual(scaledPrev.startZone[0], { x: 4, y: 4 });
  assert.ok(scaledPrev.autoBagSize >= 20);

  // 2. Custom painted board ASCII export & parse round-trip (7x5 non-square with walls and 4L)
  const customConfig = {
    name: 'Bridge Arena',
    width: 7,
    height: 5,
    bonusKind: 'CUSTOM',
    customOverrides: [
      { x: 0, y: 0, bonus: 'BLOCKED' },
      { x: 6, y: 0, bonus: 'BLOCKED' },
      { x: 0, y: 4, bonus: 'BLOCKED' },
      { x: 6, y: 4, bonus: 'BLOCKED' },
      { x: 1, y: 2, bonus: 'QUADRUPLE_LETTER' },
      { x: 5, y: 2, bonus: 'QUADRUPLE_LETTER' },
      { x: 3, y: 2, bonus: 'DOUBLE_WORD' },
      // Attempting to block start zone (3,2) must be ignored
      { x: 3, y: 2, bonus: 'BLOCKED' }
    ]
  };
  const exported = j(api.exportBoardPatternAscii(JSON.stringify(customConfig)));
  assert.equal(exported.ok, true);
  assert.match(exported.ascii, /^# Bridge Arena \(7x5\)/);
  assert.match(exported.ascii, /\b4L\b/);
  assert.match(exported.ascii, /\bX\b/);

  const reparsed = j(api.parseBoardPattern(exported.ascii));
  assert.equal(reparsed.ok, true);
  assert.equal(reparsed.width, 7);
  assert.equal(reparsed.height, 5);
  assert.equal(reparsed.name, 'Bridge Arena');
  assert.equal(
    reparsed.overrides.some((o) => o.x === 0 && o.y === 0 && o.bonus === 'BLOCKED'),
    true,
    'Corner wall should round-trip through ASCII export/import'
  );
  assert.equal(
    reparsed.overrides.some((o) => o.x === 1 && o.y === 2 && o.bonus === 'QUADRUPLE_LETTER'),
    true,
    '4L bonus should round-trip through ASCII export/import'
  );
  assert.equal(
    reparsed.overrides.some((o) => o.x === 3 && o.y === 2 && o.bonus === 'BLOCKED'),
    false,
    'Start zone square must never become BLOCKED'
  );

  // Invalid dimensions rejected cleanly
  const badPattern = j(api.parseBoardPattern('. .\n. .'));
  assert.equal(badPattern.ok, false);

  // 3. Launch a live STANDARD match using custom ruleset & custom board
  const customRuleset = {
    id: 'custom-arena-test',
    name: 'Bridge Arena',
    width: 9,
    height: 7,
    wrapH: true,
    wrapV: false,
    bonusKind: 'CUSTOM',
    customOverrides: [
      { x: 0, y: 0, bonus: 'BLOCKED' },
      { x: 8, y: 6, bonus: 'BLOCKED' },
      { x: 2, y: 3, bonus: 'QUADRUPLE_LETTER' },
      { x: 4, y: 3, bonus: 'DOUBLE_WORD' }
    ],
    rackSize: 9,
    fullRackBonus: 65,
    allowReverseH: true,
    allowReverseV: false,
    doubleBidirectionalWords: true,
    addedWords: 'ZZQX',
    bannedWords: 'THE'
  };
  const started = j(
    api.startMode(
      JSON.stringify({
        gameMode: 'STANDARD',
        mode: 'SOLO_AI',
        playerCount: 2,
        preset: customRuleset.id,
        language: 'en',
        aiLevel: 3,
        seed: 777,
        customRuleset: JSON.stringify(customRuleset)
      })
    )
  );
  assert.equal(started.ok, true, `Custom ruleset failed to start: ${started.error}`);
  assert.equal(started.state.rulesetName, 'Bridge Arena');
  assert.equal(started.state.board.width, 9);
  assert.equal(started.state.board.height, 7);
  assert.equal(started.state.wrapH, true);
  assert.equal(started.state.rack.length, 9);
  assert.equal(
    started.state.board.bonuses.some((b) => b.x === 0 && b.y === 0 && b.type === 'BLOCKED'),
    true,
    'Live board should contain painted BLOCKED wall'
  );
  assert.equal(
    started.state.board.bonuses.some((b) => b.x === 2 && b.y === 3 && b.type === 'QUADRUPLE_LETTER'),
    true,
    'Live board should contain painted 4L bonus'
  );

  // Verify custom word overrides are active in the match lexicon
  const addedLookup = j(api.lookupWord('ZZQX'));
  assert.equal(addedLookup.ok, true);
  assert.equal(addedLookup.valid, true, 'Custom addedWords must be accepted by active match lexicon');
  const bannedLookup = j(api.lookupWord('THE'));
  assert.equal(bannedLookup.ok, true);
  assert.equal(bannedLookup.valid, false, 'Custom bannedWords must be rejected by active match lexicon');
});

test('Wasm Ruleset Studio Android parity: 4..100 boards, 12..10000 bags, density caps, tile ratios, multi-language, clocks & policies', () => {
  // 1. Built-in presets expose full Android fields (languageCodes, clock, challengePolicy, density ratios)
  const initRes = j(api.init(2026));
  assert.equal(initRes.ok, true);
  j(api.loadLexicon('en', 'English (Open)', englishLexText));
  const bilingual = initRes.presets.find((p) => Array.isArray(p.languageCodes) && p.languageCodes.length > 1);
  assert.ok(bilingual, 'Expected a multi-language preset in init catalog');
  assert.ok(bilingual.languageCodes.includes('en') && bilingual.languageCodes.includes('es'));
  const stdPreset = initRes.presets.find((p) => p.id === 'STANDARD');
  assert.ok(stdPreset);
  assert.equal(typeof stdPreset.dlRatio, 'number');
  assert.equal(typeof stdPreset.clockMode, 'string');
  assert.equal(typeof stdPreset.challengePolicy, 'string');

  // 2. 4x4 minimum and 100x100 maximum board previews + density cap enforcement (sum <= 0.90)
  const prev4 = j(api.previewBonusLayout(JSON.stringify({ width: 4, height: 4, bonusKind: 'SCALED_CLASSIC' })));
  assert.equal(prev4.ok, true);
  assert.equal(prev4.width, 4);
  assert.equal(prev4.height, 4);
  assert.equal(prev4.startZone.length, 4, 'Even 4x4 board should have 2x2 start zone');
  assert.ok(prev4.counts && typeof prev4.counts.dw === 'number');

  const prev100 = j(
    api.previewBonusLayout(
      JSON.stringify({
        width: 100,
        height: 100,
        bonusKind: 'SYMMETRIC_RANDOM',
        seed: 99,
        dlRatio: 0.40,
        tlRatio: 0.30,
        dwRatio: 0.30,
        twRatio: 0.25
      })
    )
  );
  assert.equal(prev100.ok, true);
  assert.equal(prev100.width, 100);
  assert.equal(prev100.height, 100);
  const dSum = prev100.density.dlRatio + prev100.density.tlRatio + prev100.density.dwRatio + prev100.density.twRatio;
  assert.ok(dSum <= 0.901, `Density sum must be capped at 0.90, got ${dSum}`);

  // parseBoardPattern accepts 4x4 and rejects 3x3
  const ok4 = j(api.parseBoardPattern('. . . .\n. ◎ ◎ .\n. ◎ ◎ .\n. . . .'));
  assert.equal(ok4.ok, true);
  assert.equal(ok4.width, 4);
  assert.equal(ok4.height, 4);
  const bad3 = j(api.parseBoardPattern('. . .\n. ◎ .\n. . .'));
  assert.equal(bad3.ok, false);

  // 3. getTileDistribution: presets, category nudges, and scaling up to 10,000 tiles
  const defDist = j(api.getTileDistribution(JSON.stringify({ languageCodes: ['en'], width: 15, height: 15, autoScaleTileBag: true })));
  assert.equal(defDist.ok, true);
  assert.equal(defDist.totalTiles, 102);
  assert.equal(defDist.effectiveBagSize, 102);

  const vowelBoost = j(
    api.getTileDistribution(
      JSON.stringify({
        languageCodes: ['en'],
        width: 15,
        height: 15,
        autoScaleTileBag: false,
        targetTileBagSize: 5000,
        applyPreset: 'VOWEL_BOOST'
      })
    )
  );
  assert.equal(vowelBoost.ok, true);
  assert.ok(vowelBoost.vowelPercent > defDist.vowelPercent, 'VOWEL_BOOST should increase vowel share');
  assert.equal(vowelBoost.effectiveBagSize, 5000);
  const scaledTotal = vowelBoost.specs.reduce((acc, s) => acc + s.scaledCount, 0);
  assert.equal(scaledTotal, 5000);

  const extraBlanks = j(
    api.getTileDistribution(
      JSON.stringify({
        languageCodes: ['en'],
        applyPreset: 'EXTRA_BLANKS',
        nudgeCategory: 'BLANKS',
        nudgeDelta: 2
      })
    )
  );
  assert.equal(extraBlanks.ok, true);
  assert.ok(extraBlanks.blankPercent > defDist.blankPercent, 'EXTRA_BLANKS + nudge should raise blank share');

  // 4. Launch live 4x4 match & 30x30 large match with Android parity ruleset fields
  const mini4Match = j(
    api.startMode(
      JSON.stringify({
        gameMode: 'STANDARD',
        mode: 'SOLO_AI',
        playerCount: 2,
        language: 'en',
        seed: 44,
        customRuleset: JSON.stringify({
          id: 'custom-mini-4x4',
          name: 'Tiny 4x4',
          width: 4,
          height: 4,
          rackSize: 3,
          autoScaleTileBag: false,
          targetTileBagSize: 24,
          clockMode: 'PER_TURN',
          perTurnSeconds: 45,
          challengePolicy: 'FIVE_POINT_PENALTY',
          overrideLock: true,
          handicapBlankDeficit: 50,
          shiftyIntervalTurns: 4,
          shiftyLineShiftsEnabled: false,
          shiftyRingRotationEnabled: false // engine must force lines=true when both are false
        })
      })
    )
  );
  assert.equal(mini4Match.ok, true, `4x4 match failed: ${mini4Match.error}`);
  assert.equal(mini4Match.state.board.width, 4);
  assert.equal(mini4Match.state.board.height, 4);
  assert.equal(mini4Match.state.rack.length, 3);

  const giant30Match = j(
    api.startMode(
      JSON.stringify({
        gameMode: 'STANDARD',
        mode: 'SOLO_AI',
        playerCount: 2,
        language: 'en',
        seed: 303,
        customRuleset: JSON.stringify({
          id: 'custom-giant-30x30',
          name: 'Giant 30x30',
          width: 30,
          height: 30,
          rackSize: 12,
          autoScaleTileBag: false,
          targetTileBagSize: 1500,
          customTileDistribution: vowelBoost.specs.map((s) => ({
            symbol: s.symbol,
            count: s.count,
            points: s.points,
            isBlank: s.isBlank
          }))
        })
      })
    )
  );
  assert.equal(giant30Match.ok, true, `30x30 match failed: ${giant30Match.error}`);
  assert.equal(giant30Match.state.board.width, 30);
  assert.equal(giant30Match.state.board.height, 30);
  assert.equal(giant30Match.state.rack.length, 12);
  assert.equal(giant30Match.state.remainingBagCount, 1500 - 24);
});

test('PR #3 CodeRabbit Wasm fixes: board pattern export/import, zero-blank dist, explicit language lookup, Standard clock & challenge', () => {
  api.init(20261220);
  assert.equal(j(api.loadLexicon('en', 'English', englishLexText)).ok, true);
  assert.equal(j(api.loadLexicon('es', 'Spanish', spanishLexText)).ok, true);

  // 1. Exported ASCII keeps cleared start square (NONE) as '.' rather than '◎'
  const clearedExport = j(api.exportBoardPatternAscii(JSON.stringify({
    name: 'Cleared Center',
    width: 5,
    height: 5,
    bonusKind: 'CUSTOM',
    customOverrides: [{ x: 2, y: 2, bonus: 'NONE' }]
  })));
  assert.equal(clearedExport.ok, true);
  const reimported = j(api.parseBoardPattern(clearedExport.ascii));
  assert.equal(reimported.ok, true);
  const centerEntry = reimported.overrides.find((o) => o.x === 2 && o.y === 2);
  assert.equal(centerEntry?.bonus, 'NONE', 'Cleared start square must stay NONE on export/import round-trip');

  // 2. Android JSON board format ('rows') and compact ASCII format preserve case (d=2L vs D=2W) and reject unknown JSON shapes
  const androidJsonImport = j(api.parseBoardPattern(JSON.stringify({
    format: 'competitive-words-board-pattern',
    version: 1,
    name: 'Android 4x4',
    width: 4,
    height: 4,
    rows: ['d..D', '.t.T', '....', '#..#']
  })));
  assert.equal(androidJsonImport.ok, true);
  assert.equal(androidJsonImport.overrides.find((o) => o.x === 0 && o.y === 0)?.bonus, 'DOUBLE_LETTER');
  assert.equal(androidJsonImport.overrides.find((o) => o.x === 3 && o.y === 0)?.bonus, 'DOUBLE_WORD');
  assert.equal(androidJsonImport.overrides.find((o) => o.x === 1 && o.y === 1)?.bonus, 'TRIPLE_LETTER');
  assert.equal(androidJsonImport.overrides.find((o) => o.x === 3 && o.y === 1)?.bonus, 'TRIPLE_WORD');
  assert.equal(androidJsonImport.overrides.find((o) => o.x === 0 && o.y === 3)?.bonus, 'BLOCKED');

  const compactAsciiImport = j(api.parseBoardPattern('# Name: Compact\nd..D\n....\n....\n....'));
  assert.equal(compactAsciiImport.ok, true);
  assert.equal(compactAsciiImport.name, 'Compact');
  assert.equal(compactAsciiImport.overrides.find((o) => o.x === 0 && o.y === 0)?.bonus, 'DOUBLE_LETTER');
  assert.equal(compactAsciiImport.overrides.find((o) => o.x === 3 && o.y === 0)?.bonus, 'DOUBLE_WORD');

  // Hand-typed aliases accepted by Android's BoardPatternCodec also import on the web
  const aliasImport = j(api.parseBoardPattern('2lw.\n3LW.\n0...\n....'));
  assert.equal(aliasImport.ok, true, aliasImport.error);
  const aliasAt = (x, y) => aliasImport.overrides.find((o) => o.x === x && o.y === y)?.bonus;
  assert.equal(aliasAt(0, 0), 'DOUBLE_LETTER');
  assert.equal(aliasAt(1, 0), 'DOUBLE_LETTER');
  assert.equal(aliasAt(2, 0), 'DOUBLE_WORD');
  assert.equal(aliasAt(0, 1), 'TRIPLE_LETTER');
  assert.equal(aliasAt(1, 1), 'TRIPLE_LETTER');
  assert.equal(aliasAt(2, 1), 'TRIPLE_WORD');
  assert.equal(aliasAt(0, 2), undefined);

  const badJsonShape = j(api.parseBoardPattern(JSON.stringify({ name: 'Bad', width: 5, height: 5, unknownKey: [] })));
  assert.equal(badJsonShape.ok, false, 'Unsupported JSON board shapes must be rejected instead of importing empty board');

  // 3. Explicit custom tile distribution without blank row keeps blank count at 0
  const zeroBlankDist = j(api.getTileDistribution(JSON.stringify({
    languageCodes: ['en'],
    customTileDistribution: [{ symbol: 'A', count: 10, points: 1, isBlank: false }]
  })));
  assert.equal(zeroBlankDist.ok, true);
  const blankRow = zeroBlankDist.specs.find((s) => s.isBlank);
  assert.equal(blankRow?.count, 0, 'Absent blank row in explicit custom distribution must stay 0');

  // 4. Explicit lookupWordInLanguage('gato', 'en') does NOT search composite Spanish dictionary during active bilingual match
  const biling = j(api.startMode(JSON.stringify({
    gameMode: 'STANDARD',
    mode: 'PASS_AND_PLAY',
    playerCount: 2,
    preset: 'BILINGUAL_EN_ES',
    language: 'en',
    seed: 901
  })));
  assert.equal(biling.ok, true);
  assert.equal(j(api.lookupWord('gato')).valid, true, 'Composite lookupWord accepts Spanish word in bilingual match');
  assert.equal(j(api.lookupWordInLanguage('gato', 'en')).valid, false, 'Explicit English lookup must not use Spanish dictionary');
  assert.equal(j(api.lookupWordInLanguage('gato', 'es')).valid, true);

  // 5. Standard match clock ticks and expires via tickSession
  const timed = j(api.startMode(JSON.stringify({
    gameMode: 'STANDARD',
    mode: 'PASS_AND_PLAY',
    playerCount: 2,
    language: 'en',
    seed: 902,
    customRuleset: JSON.stringify({
      id: 'timed-test',
      name: 'Timed 15s',
      width: 7,
      height: 7,
      clockMode: 'PER_TURN',
      perTurnSeconds: 15
    })
  })));
  assert.equal(timed.ok, true);
  assert.equal(timed.state.matchClock?.mode, 'PER_TURN');
  assert.equal(timed.state.matchClock?.activeRemainingMs, 15000);
  // Tick 3x 5000ms -> 15000ms elapsed -> auto-pass advances activeSeatIndex from 0 to 1
  j(api.tickSession(5000));
  j(api.tickSession(5000));
  const expired = j(api.tickSession(5000));
  assert.equal(expired.ok, true);
  assert.equal(expired.changed, true);
  assert.equal(expired.state.activeSeatIndex, 1, 'Per-turn clock expiry must advance turn to seat 1');

  // 6. Standard challenge policy exposes pendingChallenge and handles CHALLENGE action with bag restoration
  const challMatch = j(api.startMode(JSON.stringify({
    gameMode: 'STANDARD',
    mode: 'PASS_AND_PLAY',
    playerCount: 2,
    language: 'en',
    seed: 903,
    customRuleset: JSON.stringify({
      id: 'challenge-test',
      name: 'Challenge Test',
      width: 7,
      height: 7,
      challengePolicy: 'DOUBLE_CHALLENGE',
      customTileDistribution: [
        { symbol: 'Q', count: 15, points: 10, isBlank: false },
        { symbol: 'Z', count: 15, points: 10, isBlank: false }
      ]
    })
  })));
  assert.equal(challMatch.ok, true);
  const bagBefore = challMatch.state.remainingBagCount;
  const r0 = challMatch.state.rack;
  const provPlay = j(api.applySeatAction(0, JSON.stringify({
    type: 'PLAY',
    placements: [
      { x: 3, y: 3, tileId: r0[0].id },
      { x: 4, y: 3, tileId: r0[1].id }
    ]
  })));
  assert.equal(provPlay.ok, true, `Provisional play should be accepted under DOUBLE_CHALLENGE: ${provPlay.error}`);
  assert.ok(provPlay.state.pendingChallenge, 'pendingChallenge must be serialized after provisional play');
  assert.equal(provPlay.state.pendingChallenge.canChallenge, false, 'Mover seat 0 must not be allowed to challenge own play');
  assert.equal(j(api.getStateForSeat(1)).state.pendingChallenge.canChallenge, true, 'Opponent seat 1 must be allowed to challenge');

  const challRes = j(api.applySeatAction(1, JSON.stringify({ type: 'CHALLENGE' })));
  assert.equal(challRes.ok, true, `CHALLENGE action should succeed: ${challRes.error}`);
  assert.equal(challRes.state.pendingChallenge, undefined);
  assert.equal(challRes.state.board.tiles.length, 0, 'Upheld challenge must retract tiles from board');
  assert.equal(challRes.state.remainingBagCount, bagBefore, 'Upheld challenge must restore drawn tiles to bag');

  // The computer challenges a fake word by itself, then still takes its own turn
  const vsAi = j(api.startMode(JSON.stringify({
    gameMode: 'STANDARD',
    mode: 'SOLO_VS_AI',
    playerCount: 2,
    language: 'en',
    seed: 904,
    customRuleset: JSON.stringify({ id: 'challenge-ai', name: 'Challenge AI', challengePolicy: 'DOUBLE_CHALLENGE' })
  })));
  assert.equal(vsAi.ok, true);
  assert.equal(vsAi.state.seats[1].kind, 'AI');
  const mid = Math.floor(vsAi.state.board.width / 2);
  const letters = vsAi.state.rack.filter((t) => !t.isBlank).slice(0, 5);
  const fake = j(api.applySeatAction(0, JSON.stringify({
    type: 'PLAY',
    placements: letters.map((t, i) => ({ x: mid + i, y: mid, tileId: t.id }))
  })));
  assert.equal(fake.ok, true, fake.error);
  const aiChallenge = j(api.computeAiTurn(250));
  assert.equal(aiChallenge.decisionKind, 'CHALLENGE');
  assert.equal(aiChallenge.state.board.tiles.length, 0, 'The fake word must come off the board');
  assert.equal(aiChallenge.state.scores?.[0] ?? aiChallenge.state.seats[0].score ?? 0, 0);
  assert.equal(aiChallenge.state.remainingBagCount, vsAi.state.remainingBagCount);
  assert.equal(aiChallenge.state.activeSeatIndex, 1, 'The computer still has its turn');
  const aiMove = j(api.computeAiTurn(250));
  assert.equal(aiMove.ok, true);
  assert.notEqual(aiMove.decisionKind, 'CHALLENGE');
  assert.equal(aiMove.state.activeSeatIndex, 0);

  // 7. Strict JSON board row validation rejects non-string tokens (e.g. numbers)
  const badNumRows = j(api.parseBoardPattern('{"rows":[4444,4444,4444,4444]}'));
  assert.equal(badNumRows.ok, false, 'JSON board rows with numeric elements must be rejected');
  const badMixedRows = j(api.parseBoardPattern('{"rows":["....",null,"....","...."]}'));
  assert.equal(badMixedRows.ok, false, 'JSON board rows with null elements must be rejected');
});

test('Deep WASM edge cases: malformed item targets, engine declines, mixed FFA_GROWING, Unicode theme trimming, failed challenges, chess forfeit, and compact # board rows', () => {
  api.init(2026);
  assert.equal(j(api.loadLexicon('en', 'English', englishLexText)).ok, true);

  // 1. parseItemTargetOrNull rejects malformed targetTileIds and malformed BOARD_WORD coords
  const itemStart = j(api.startMode(JSON.stringify({
    gameMode: 'ITEM_MODE',
    mode: 'PASS_AND_PLAY',
    playerCount: 2,
    language: 'en',
    boardSize: 9,
    starterItemsOnly: true,
    seed: 1201
  })));
  assert.equal(itemStart.ok, true);
  const starterId = itemStart.state.itemMode.inventory[0]?.instanceId;
  assert.ok(starterId, 'Expected starter item instanceId');
  const badTileIds = j(api.applySeatAction(0, JSON.stringify({
    type: 'USE_ITEM',
    instanceId: starterId,
    targetKind: 'RACK_TILES',
    targetTileIds: [1, 'bad']
  })));
  assert.equal(badTileIds.ok, false, 'Malformed targetTileIds must be rejected');
  const badWordCoords = j(api.applySeatAction(0, JSON.stringify({
    type: 'USE_ITEM',
    instanceId: starterId,
    targetKind: 'BOARD_WORD',
    coords: [{ x: 'nope', y: 0 }]
  })));
  assert.equal(badWordCoords.ok, false, 'Malformed BOARD_WORD coords must be rejected');

  // 2. Engine decline checks: GRIDLOCK_SHIFT delta:0, BLITZ_DUMP while paused, BLITZ_PAUSE after FINISH
  const gl = j(api.startMode(JSON.stringify({ gameMode: 'GRIDLOCK_SMALL', language: 'en', seed: 1202 })));
  assert.equal(gl.ok, true);
  const noopShift = j(api.applySeatAction(0, JSON.stringify({ type: 'GRIDLOCK_SHIFT', axis: 'ROW', index: 0, delta: 0 })));
  assert.equal(noopShift.ok, false, 'GRIDLOCK_SHIFT with delta 0 must be rejected');

  const blitz = j(api.startMode(JSON.stringify({ gameMode: 'SPEED_BLITZ', language: 'en', seed: 1203 })));
  assert.equal(blitz.ok, true);
  assert.equal(j(api.applySeatAction(0, JSON.stringify({ type: 'BLITZ_PAUSE' }))).ok, true);
  assert.equal(j(api.applySeatAction(0, JSON.stringify({ type: 'FINISH' }))).ok, true);
  const dumpAfterFinish = j(api.applySeatAction(0, JSON.stringify({ type: 'BLITZ_DUMP' })));
  assert.equal(dumpAfterFinish.ok, false, 'BLITZ_DUMP after FINISH must be rejected');
  const pauseAfterFinish = j(api.applySeatAction(0, JSON.stringify({ type: 'BLITZ_PAUSE' })));
  assert.equal(pauseAfterFinish.ok, false, 'BLITZ_PAUSE after FINISH must be rejected');

  // 3. Mixed Humans + AI Bot in FFA_GROWING conserves tiles and scales bag beyond 2-player baseline
  const ffaGrow2p = j(api.startMode(JSON.stringify({
    gameMode: 'FFA_GROWING',
    language: 'en',
    seed: 1204,
    seats: [
      { playerId: 'h1', displayName: 'Host', kind: 'HUMAN' },
      { playerId: 'h2', displayName: 'Guest', kind: 'HUMAN' }
    ]
  })));
  assert.equal(ffaGrow2p.ok, true);
  const pool2p = ffaGrow2p.state.remainingBagCount +
    j(api.getStateForSeat(0)).state.rack.length +
    j(api.getStateForSeat(1)).state.rack.length;

  const ffaGrowMixed = j(api.startMode(JSON.stringify({
    gameMode: 'FFA_GROWING',
    language: 'en',
    seed: 1204,
    seats: [
      { playerId: 'h1', displayName: 'Host', kind: 'HUMAN' },
      { playerId: 'h2', displayName: 'Guest', kind: 'HUMAN' },
      { playerId: 'b1', displayName: 'Bot', kind: 'AI', aiTier: 4 }
    ]
  })));
  assert.equal(ffaGrowMixed.ok, true, `Mixed FFA_GROWING failed: ${ffaGrowMixed.error}`);
  assert.equal(ffaGrowMixed.state.seats.length, 3);
  assert.equal(ffaGrowMixed.state.seats.filter((s) => s.kind === 'AI').length, 1);
  const s0 = j(api.getStateForSeat(0)).state;
  const s1 = j(api.getStateForSeat(1)).state;
  const s2 = j(api.getStateForSeat(2)).state;
  const pool3p = s0.remainingBagCount + s0.rack.length + s1.rack.length + s2.rack.length;
  assert.ok(pool3p > pool2p, `3-seat FFA_GROWING tile pool (${pool3p}) should exceed 2-seat pool (${pool2p})`);
  const allTileIds = [...s0.rack, ...s1.rack, ...s2.rack].map((t) => t.id);
  assert.equal(new Set(allTileIds).size, allTileIds.length, 'All 3 FFA_GROWING racks must be disjoint');
  assert.equal(j(api.tickSession(500)).ok, true);

  // 4. WASM CorePlatform \p{Nd}: superscripts/fractions (², ½) are trimmed in Theme Mode customThemeWords
  const customWordsRaw = [
    'APPLE²', 'BANANA½', 'CHERRY!', 'DATES', 'ELDER',
    'FIGGY', 'GRAPE', 'HONEY', 'KIWIS', 'LEMON',
    'MANGO', 'OLIVE', 'PEACH', 'PLUMS', 'MELON'
  ].join(', ');
  const themeRes = j(api.startMode(JSON.stringify({
    gameMode: 'THEME_MODE',
    mode: 'PASS_AND_PLAY',
    playerCount: 2,
    language: 'en',
    customThemeName: 'Fruit Lab',
    customThemeWords: customWordsRaw,
    seed: 1205
  })));
  assert.equal(themeRes.ok, true, `Custom theme with Unicode superscripts/fractions failed: ${themeRes.error}`);
  assert.match(themeRes.state.rulesetName, /Fruit Lab/);
  assert.equal(j(api.lookupWord('apple')).valid, true, 'APPLE² must trim ² and be valid in custom theme');
  assert.equal(j(api.lookupWord('banana')).valid, true, 'BANANA½ must trim ½ and be valid in custom theme');
  assert.equal(j(api.lookupWord('quartz')).valid, false, 'Out-of-theme word must be invalid in custom theme');

  // 5. Standard CHALLENGE failed paths: FIVE_POINT_PENALTY (+5 to mover, challenger keeps turn) & DOUBLE_CHALLENGE (challenger loses turn)
  const makeValidChallengeMatch = (policy) => {
    const res = j(api.startMode(JSON.stringify({
      gameMode: 'STANDARD',
      mode: 'PASS_AND_PLAY',
      playerCount: 2,
      language: 'en',
      seed: 1206,
      customRuleset: JSON.stringify({
        id: `failed-chall-${policy}`,
        name: `Challenge ${policy}`,
        width: 7,
        height: 7,
        challengePolicy: policy,
        customTileDistribution: [
          { symbol: 'A', count: 15, points: 1, isBlank: false },
          { symbol: 'T', count: 15, points: 1, isBlank: false }
        ]
      })
    })));
    assert.equal(res.ok, true);
    const r0 = res.state.rack;
    const tileA = r0.find((t) => t.symbol === 'A');
    const tileT = r0.find((t) => t.symbol === 'T');
    assert.ok(tileA && tileT, 'Rack should contain A and T');
    const play = j(api.applySeatAction(0, JSON.stringify({
      type: 'PLAY',
      placements: [
        { x: 3, y: 3, tileId: tileA.id },
        { x: 4, y: 3, tileId: tileT.id }
      ]
    })));
    assert.equal(play.ok, true, `Valid provisional play AT failed: ${play.error}`);
    return play.state;
  };

  const fivePtAfterPlay = makeValidChallengeMatch('FIVE_POINT_PENALTY');
  const moverScoreBeforeFive = fivePtAfterPlay.seats[0].score;
  const fivePtFailed = j(api.applySeatAction(1, JSON.stringify({ type: 'CHALLENGE' })));
  assert.equal(fivePtFailed.ok, true);
  assert.equal(fivePtFailed.state.seats[0].score, moverScoreBeforeFive + 5, 'Failed FIVE_POINT_PENALTY challenge awards +5 pts to mover');
  assert.equal(fivePtFailed.state.activeSeatIndex, 1, 'Challenger keeps turn after failed FIVE_POINT_PENALTY challenge');
  assert.equal(fivePtFailed.state.board.tiles.length, 2, 'Valid tiles remain on board after failed challenge');

  const dblAfterPlay = makeValidChallengeMatch('DOUBLE_CHALLENGE');
  const moverScoreBeforeDbl = dblAfterPlay.seats[0].score;
  const dblFailed = j(api.applySeatAction(1, JSON.stringify({ type: 'CHALLENGE' })));
  assert.equal(dblFailed.ok, true);
  assert.equal(dblFailed.state.seats[0].score, moverScoreBeforeDbl, 'DOUBLE_CHALLENGE does not add 5 pts');
  assert.equal(dblFailed.state.activeSeatIndex, 0, 'Challenger forfeits turn back to seat 0 on failed DOUBLE_CHALLENGE');
  assert.equal(dblFailed.state.board.tiles.length, 2);

  // 6. CHESS_CLOCK with FORFEIT_ON_EXPIRY finishes the match when active player's clock hits 0 (min chessTotalSeconds = 60)
  const chessForfeit = j(api.startMode(JSON.stringify({
    gameMode: 'STANDARD',
    mode: 'PASS_AND_PLAY',
    playerCount: 2,
    language: 'en',
    seed: 1207,
    customRuleset: JSON.stringify({
      id: 'chess-forfeit-test',
      name: 'Chess Forfeit 60s',
      width: 7,
      height: 7,
      clockMode: 'CHESS_CLOCK',
      chessTotalSeconds: 60,
      overtimePolicy: 'FORFEIT_ON_EXPIRY'
    })
  })));
  assert.equal(chessForfeit.ok, true);
  let forfeited = null;
  for (let i = 0; i < 12; i++) {
    forfeited = j(api.tickSession(5000));
  }
  assert.equal(forfeited.ok, true);
  assert.equal(forfeited.state.status, 'FINISHED', 'FORFEIT_ON_EXPIRY must finish match when chess clock expires');

  // 7. Compact ASCII board rows starting with # (BLOCKED) must NOT be discarded as comments
  const compactBlocked = j(api.parseBoardPattern('#..#\n....\n....\n#..#'));
  assert.equal(compactBlocked.ok, true, `Compact # board pattern failed: ${compactBlocked.error}`);
  assert.equal(compactBlocked.width, 4);
  assert.equal(compactBlocked.height, 4);
  const blockedCorners = compactBlocked.overrides.filter((o) => o.bonus === 'BLOCKED');
  assert.equal(blockedCorners.length, 4, 'All 4 # corner squares must be parsed as BLOCKED');
});

test('Regression guard: standalone SHIFTY mode and mixed Human+AI seats across Standard, Shifty, and Item Mode', () => {
  // 1. Standalone SHIFTY gameMode works directly (used by browser multiplayer and direct launches)
  const shiftyRes = j(api.startMode(JSON.stringify({
    gameMode: 'SHIFTY',
    language: 'en',
    boardSize: 9,
    shiftyIntervalTurns: 2,
    shiftyLineShiftsEnabled: true,
    shiftyRingRotationEnabled: true,
    seed: 202601,
    seats: [
      { playerId: 'human-0', displayName: 'Alice', kind: 'HUMAN' },
      { playerId: 'human-1', displayName: 'Bob', kind: 'HUMAN' },
      { playerId: 'ai-2', displayName: 'AI Club', kind: 'AI', aiTier: 6, aiStyle: 'BALANCED' }
    ]
  })));
  assert.equal(shiftyRes.ok, true, `Standalone SHIFTY mode failed: ${shiftyRes.error}`);
  assert.equal(shiftyRes.state.board.width, 9);
  assert.equal(shiftyRes.state.board.height, 9);
  assert.equal(shiftyRes.state.shiftyEnabled, true, 'Standalone SHIFTY mode must enable shiftyEnabled in state');
  assert.deepEqual(
    shiftyRes.state.seats.map((s) => s.kind),
    ['HUMAN', 'HUMAN', 'AI'],
    'SHIFTY mode must honor mixed Human + AI seats'
  );

  // 2. Mixed Human + AI seats in STANDARD and ITEM_MODE
  for (const gameMode of ['STANDARD', 'ITEM_MODE']) {
    const res = j(api.startMode(JSON.stringify({
      gameMode,
      language: 'en',
      boardSize: 11,
      seed: 202602,
      seats: [
        { playerId: 'human-0', displayName: 'You', kind: 'HUMAN' },
        { playerId: 'human-1', displayName: 'Player 2', kind: 'HUMAN' },
        { playerId: 'ai-2', displayName: 'AI Intermediate', kind: 'AI', aiTier: 5, aiStyle: 'BALANCED' }
      ]
    })));
    assert.equal(res.ok, true, `${gameMode} mixed Human+AI failed: ${res.error}`);
    assert.deepEqual(
      res.state.seats.map((s) => s.kind),
      ['HUMAN', 'HUMAN', 'AI'],
      `${gameMode} must preserve exact 2 Humans + 1 AI seat mix`
    );
  }
});

test('Deterministic appliedAction AI replay and exportMatchReplay (HTML + JSON)', () => {
  const cfg = {
    gameMode: 'SHIFTY',
    mode: 'SOLO_AI',
    playerCount: 2,
    language: 'en',
    boardSize: 9,
    aiLevel: 4,
    shiftyIntervalTurns: 2,
    seed: 987654321
  };
  const start = j(api.startMode(JSON.stringify(cfg)));
  assert.equal(start.ok, true);

  // Human plays a hint move (or passes if none) and AI takes its turn
  const hint = j(api.suggestHint(600));
  const humanAction = (hint.ok && hint.found && hint.placements?.length)
    ? { type: 'PLAY', placements: hint.placements }
    : { type: 'PASS' };
  const afterHuman = j(api.applySeatAction(0, JSON.stringify(humanAction)));
  assert.equal(afterHuman.ok, true);

  const aiRes = j(api.computeAiTurn(900));
  assert.equal(aiRes.ok, true);
  assert.equal(aiRes.appliedSeatIndex, 1);
  assert.ok(aiRes.appliedAction && typeof aiRes.appliedAction.type === 'string', 'computeAiTurn must emit appliedAction');

  // Export interactive HTML + JSON replay
  const exported = j(api.exportMatchReplay());
  assert.equal(exported.ok, true, `exportMatchReplay failed: ${exported.error}`);
  assert.match(exported.htmlFilename, /-replay\.html$/);
  assert.match(exported.jsonFilename, /\.json$/);
  assert.equal(exported.turnCount, 2);
  assert.match(exported.html, /<!doctype html>/i);
  assert.match(exported.html, /id="replay-data"/);
  const parsedJson = JSON.parse(exported.json);
  assert.equal(parsedJson.format, 'competitive-words-replay-v1');
  assert.equal(parsedJson.modeFamily, 'SHIFTY');
  assert.equal(parsedJson.turns.length, 2);

  // Replaying exact seed + humanAction + aiRes.appliedAction via applySeatAction reproduces identical board & scores
  const replayStart = j(api.startMode(JSON.stringify(cfg)));
  assert.equal(replayStart.ok, true);
  const r1 = j(api.applySeatAction(0, JSON.stringify(humanAction)));
  assert.equal(r1.ok, true);
  const r2 = j(api.applySeatAction(aiRes.appliedSeatIndex, JSON.stringify(aiRes.appliedAction)));
  assert.equal(r2.ok, true);
  const r2View = j(api.getState());
  assert.equal(r2View.ok, true);
  assert.deepEqual(r2View.state.seats.map((s) => s.score), aiRes.state.seats.map((s) => s.score));
  assert.deepEqual(r2View.state.board.tiles, aiRes.state.board.tiles);
  assert.deepEqual(r2View.state.rack, aiRes.state.rack);

  // Non-turn modes like Gridlock return a clean ok:false error
  const gl = j(api.startMode(JSON.stringify({ gameMode: 'GRIDLOCK_SMALL', language: 'en', isoDate: '2026-06-15' })));
  assert.equal(gl.ok, true);
  const glExport = j(api.exportMatchReplay());
  assert.equal(glExport.ok, false);
});



// Plays a match the way app.js does, journaling each step, then replays the journal and compares every position.
let englishReady = false;
function ensureEnglish() {
  if (englishReady) return;
  api.init(2026);
  assert.equal(j(api.loadLexicon('en', 'English', englishLexText)).ok, true);
  englishReady = true;
}

function playAndReplay(cfg, { steps = 8, tickMsPerTurn = 0 } = {}) {
  const position = () => {
    const s = j(api.getState()).state;
    return {
      scores: s.seats.map((x) => x.score),
      tiles: s.board.tiles.map((t) => `${t.x},${t.y},${t.symbol}`).sort(),
      rack: s.rack.map((t) => t.id),
      active: s.activeSeatIndex,
      bag: s.remainingBagCount,
      clock: s.matchClock?.activeRemainingMs,
      status: s.status
    };
  };
  ensureEnglish();
  const journal = [];
  const positions = [];
  const record = (step, res) => {
    assert.equal(res.ok, true, `${cfg.gameMode} ${step.kind} failed: ${res.error}`);
    journal.push(res.decisions ? { ...step, decisions: res.decisions } : step);
    positions.push(position());
    return res.state;
  };
  const act = (action, seatIndex = -1) => {
    const res = j(api.applySeatAction(seatIndex, JSON.stringify(action)));
    return res.ok ? record({ kind: 'ACTION', seatIndex, action }, res) : null;
  };

  const start = j(api.startMode(JSON.stringify(cfg)));
  assert.equal(start.ok, true, `${cfg.gameMode} failed to start: ${start.error}`);
  let state = start.state;
  let aiTurns = 0;
  while (journal.length < steps && state.status === 'IN_PROGRESS') {
    if (tickMsPerTurn) {
      state = record({ kind: 'TICK', deltaMs: 1000, count: 1 }, j(api.tickSession(1000)));
      for (let ms = 1000; ms < tickMsPerTurn; ms += 1000) {
        state = record({ kind: 'TICK', deltaMs: 1000, count: 1 }, j(api.tickSession(1000)));
      }
      if (state.status !== 'IN_PROGRESS') break;
    }
    const draftSeat = state.special?.pendingDraftSeatIndex;
    if (state.seats[draftSeat ?? state.activeSeatIndex].kind === 'AI') {
      aiTurns++;
      state = record({ kind: 'AI_TURN', budgetMs: 1100 }, j(api.computeAiTurn(1100)));
    } else if (draftSeat != null) {
      state = act({ type: 'DRAFT_AUTO' }, draftSeat);
    } else {
      const hint = j(api.suggestHint(300));
      const next = (hint.found && act({ type: 'PLAY', placements: hint.placements })) || act({ type: 'PASS' });
      if (!next) break;
      state = next;
    }
  }

  assert.equal(j(api.startMode(JSON.stringify(cfg))).ok, true);
  journal.forEach((step, i) => {
    const res = j(api.replayStep(JSON.stringify(step)));
    assert.equal(res.ok, true, `${cfg.gameMode} step ${i + 1} (${step.kind}) did not replay: ${res.error}`);
    assert.deepEqual(position(), positions[i], `${cfg.gameMode} differs after step ${i + 1} (${step.kind})`);
  });
  return { journal, aiTurns };
}

test('Saved matches replay exactly in every AI mode', () => {
  const base = { mode: 'SOLO_AI', playerCount: 2, language: 'en', aiLevel: 5, boardSize: 11, seed: 777 };
  for (const gameMode of ['STANDARD', 'GROWING_COMPETITIVE', 'DRAFT', 'ITEM_MODE', 'TERRITORY']) {
    const { journal, aiTurns } = playAndReplay({ ...base, gameMode });
    assert.ok(aiTurns >= 2, `${gameMode} should include AI turns`);
    assert.ok(journal.filter((s) => s.kind === 'AI_TURN').every((s) => s.decisions?.length), `${gameMode} must record AI decisions`);
  }
  const duplicate = playAndReplay({ ...base, gameMode: 'DUPLICATE' }, { steps: 4 });
  assert.ok(duplicate.journal.every((s) => s.decisions?.length), 'Duplicate rounds must record the AI decision');
});

test('Saved matches replay exactly after tiles were sorted and swapped', () => {
  ensureEnglish();
  for (const gameMode of ['STANDARD', 'ITEM_MODE', 'THEME_MODE', 'GROWING_COOPERATIVE', 'CLEAR_BAG', 'DAILY_BRIDGE']) {
    const cfg = { gameMode, mode: 'PASS_AND_PLAY', playerCount: 2, language: 'en', isoDate: '2026-12-30', seed: 4242 };
    assert.equal(j(api.startMode(JSON.stringify(cfg))).ok, true);
    const journal = [];
    for (const order of ['SHUFFLE', 'HIGH_POINTS', 'ALPHABETICAL']) {
      const sorted = j(api.sortSeatRack(-1, order));
      const action = { type: 'SWAP', tileIds: sorted.state.rack.slice(0, 3).map((t) => t.id) };
      const swapped = j(api.applySeatAction(-1, JSON.stringify(action)));
      journal.push(sorted.step);
      if (swapped.ok) journal.push({ kind: 'ACTION', seatIndex: -1, action });
    }
    assert.ok(journal.length > 3, `${gameMode} should include swaps`);
    const racks = () => [0, 1].map((seat) => j(api.getStateForSeat(seat)).state?.rack);
    const expected = racks();
    assert.equal(j(api.startMode(JSON.stringify(cfg))).ok, true);
    for (const step of journal) assert.equal(j(api.replayStep(JSON.stringify(step))).ok, true, `${gameMode} ${step.kind}`);
    assert.deepEqual(racks(), expected, `${gameMode} must deal the same tiles again`);
  }
  const stranger = { kind: 'RACK_ORDER', seatIndex: 0, tileIds: [1, 2, 3] };
  assert.equal(j(api.replayStep(JSON.stringify(stranger))).ok, false, 'Another rack must not be accepted');
});

test('A room host sorts their own tiles while everyone plays at once', () => {
  ensureEnglish();
  const cfg = { gameMode: 'FREE_FOR_ALL', mode: 'PASS_AND_PLAY', playerCount: 2, language: 'en', seed: 11 };
  assert.equal(j(api.startMode(JSON.stringify(cfg))).ok, true);
  const rackOf = (seat) => j(api.getStateForSeat(seat)).state.rack.map((t) => t.id);
  const [host, guest] = [rackOf(0), rackOf(1)];
  const sorted = j(api.sortSeatRack(1, 'ALPHABETICAL'));
  assert.equal(sorted.state.visibleRackSeat, 1);
  assert.deepEqual(rackOf(0), host, 'Nobody else’s tiles may move');
  assert.deepEqual([...rackOf(1)].sort(), [...guest].sort());
});

test('Every hint can be played, also when it takes a blank off the board', () => {
  ensureEnglish();
  let blanksTaken = 0;
  for (const gameMode of ['GROWING_COOPERATIVE', 'ITEM_MODE', 'FREE_FOR_ALL']) {
    for (const seed of [1, 2, 3]) {
      const cfg = { gameMode, mode: 'PASS_AND_PLAY', playerCount: 2, language: 'en', seed };
      let { state } = j(api.startMode(JSON.stringify(cfg)));
      assert.equal(state.allowStealBlank, true);
      for (let turn = 0; turn < 25 && state.status === 'IN_PROGRESS'; turn++) {
        const hint = j(api.suggestHint(300));
        if (!hint.found) break;
        const play = { placements: hint.placements, blankExchanges: hint.blankExchanges };
        const where = `${gameMode} seed ${seed} turn ${turn}`;
        assert.equal(j(api.previewSeatMove(-1, JSON.stringify(play))).valid, true, where);
        const res = j(api.applySeatAction(-1, JSON.stringify({ type: 'PLAY', ...play })));
        assert.equal(res.ok, true, `${where}: ${res.error}`);
        if (hint.blankExchanges.length) blanksTaken++;
        state = res.state;
      }
    }
  }
  assert.ok(blanksTaken > 0, 'These games must include a blank taken off the board');

  j(api.startMode(JSON.stringify({ gameMode: 'FREE_FOR_ALL', mode: 'PASS_AND_PLAY', playerCount: 2, language: 'en', seed: 1 })));
  const theirs = j(api.getStateForSeat(1)).state.rack.map((t) => t.id);
  const hint = j(api.suggestSeatHint(1, 300));
  assert.ok(hint.placements.length && hint.placements.every((p) => theirs.includes(p.tileId)), 'A hint for a seat uses its tiles');
});

test('Saved AI turns replay the recorded move instead of searching again', () => {
  const cfg = { gameMode: 'GROWING_COMPETITIVE', mode: 'SOLO_AI', playerCount: 2, language: 'en', aiLevel: 5, seed: 777 };
  const { journal } = playAndReplay(cfg, { steps: 2 });
  assert.equal(j(api.startMode(JSON.stringify(cfg))).ok, true);
  assert.equal(j(api.replayStep(JSON.stringify(journal[0]))).ok, true);
  const swap = j(api.getStateForSeat(1)).state.rack.slice(0, 2).map((t) => t.id);
  const res = j(api.replayStep(JSON.stringify({ kind: 'AI_TURN', decisions: [{ type: 'SWAP', tileIds: swap }] })));
  assert.equal(res.ok, true, res.error);
  assert.equal(res.state.seats[1].score, 0, 'The AI must take the recorded swap');
  assert.equal(j(api.replayStep(JSON.stringify({ kind: 'AI_TURN', decisions: [{ type: 'NOPE' }] }))).ok, false);
});

test('Saved matches replay clock time, including turns that timed out and board decay', () => {
  const timed = {
    gameMode: 'STANDARD', mode: 'PASS_AND_PLAY', playerCount: 2, language: 'en', seed: 5,
    customRuleset: JSON.stringify({ id: 'clock', name: 'Clock', width: 11, height: 11, clockMode: 'PER_TURN', perTurnSeconds: 15 })
  };
  playAndReplay(timed, { steps: 40, tickMsPerTurn: 16000 });
  playAndReplay({
    gameMode: 'GROWING_COMPETITIVE', mode: 'SOLO_AI', playerCount: 2, language: 'en', aiLevel: 5, hardModeDecay: true, seed: 9
  }, { steps: 24, tickMsPerTurn: 6000 });

  // A run of ticks is stored as one step
  assert.equal(j(api.startMode(JSON.stringify(timed))).ok, true);
  assert.equal(j(api.replayStep(JSON.stringify({ kind: 'TICK', deltaMs: 500, count: 30 }))).ok, true);
  assert.equal(j(api.getState()).state.activeSeatIndex, 1, '15 seconds of ticks must time out the first turn');
});

test('Replay export shows Shifty boards as they stood on each turn, with styled bonus squares', () => {
  ensureEnglish();
  assert.equal(j(api.startMode(JSON.stringify({
    gameMode: 'SHIFTY', mode: 'PASS_AND_PLAY', playerCount: 2, language: 'en', boardSize: 9, shiftyIntervalTurns: 2, seed: 11
  }))).ok, true);
  const boards = [];
  const key = (tiles) => tiles.map((t) => `${t.x},${t.y},${t.symbol}`).sort();
  for (let i = 0; i < 7; i++) {
    const hint = j(api.suggestHint(250));
    const action = hint.found ? { type: 'PLAY', placements: hint.placements } : { type: 'PASS' };
    boards.push(key(j(api.applySeatAction(-1, JSON.stringify(action))).state.board.tiles));
  }
  const { html, json } = j(api.exportMatchReplay());
  assert.ok(JSON.parse(json).shiftHistory.length >= 2);
  const embedded = JSON.parse(html.match(/id="turn-boards" type="application\/json">(.*?)<\/script>/s)[1]);
  assert.deepEqual(embedded.map(key), boards);
  for (const { type } of JSON.parse(json).board.bonuses) {
    assert.ok(html.includes(`.cell.b-${type}{`), `Replay page has no style for ${type}`);
  }
});

test('Hyper Blitz: the person can preview, sort, ask for a hint and play while the computer is the active seat', () => {
  ensureEnglish();
  const cfg = { gameMode: 'ITEM_MODE', language: 'en', boardSize: 11, aiLevel: 9, seed: 51 };
  assert.equal(j(api.startMode(JSON.stringify(cfg))).ok, true);
  const placements = [15, 51, 2, 27, 46, 14, 10].map((tileId, i) => ({ x: 4 + i, y: 5, tileId, blank: '' }));
  let s;
  for (const step of [
    { kind: 'ACTION', seatIndex: 0, action: { type: 'PASS' } },
    { kind: 'AI_TURN', decisions: [{ type: 'PLAY', placements }] },
    { kind: 'ACTION', seatIndex: 0, action: { type: 'PASS' } },
    { kind: 'AI_TURN' }
  ]) {
    const res = j(api.replayStep(JSON.stringify(step)));
    assert.equal(res.ok, true, res.error);
    s = res.state;
  }
  assert.equal(s.simultaneousPlay, true);
  assert.equal(s.activeSeatIndex, 1);
  assert.equal(s.visibleRackSeat, 0);

  const mine = s.rack.map((t) => t.id).sort();
  const hint = j(api.suggestHint(250));
  assert.equal(hint.found, true);
  assert.ok(hint.placements.every((p) => mine.includes(p.tileId)), 'The hint must use my tiles');
  assert.equal(j(api.previewMove(JSON.stringify(hint.placements))).valid, true);

  const sorted = j(api.sortRack('ALPHABETICAL')).state;
  assert.deepEqual(sorted.rack.map((t) => t.id).sort(), mine);
  const letters = sorted.rack.filter((t) => !t.isBlank).map((t) => t.symbol);
  assert.deepEqual(letters, [...letters].sort());

  const played = j(api.applySeatAction(-1, JSON.stringify({ type: 'PLAY', placements: hint.placements })));
  assert.equal(played.ok, true, played.error);
  assert.ok(played.state.seats[0].score > 0);
  assert.equal(played.state.seats[1].score, s.seats[1].score);
});

test('Daily Board Clear deals the same puzzle as the Android app', () => {
  ensureEnglish();
  const res = j(api.startMode(JSON.stringify({ gameMode: 'DAILY_BOARD_CLEAR', language: 'en', isoDate: '2026-05-10' })));
  assert.equal(res.ok, true, res.error);
  const letters = res.state.board.tiles
    .sort((a, b) => a.y - b.y || a.x - b.x)
    .map((t) => `${t.x},${t.y},${t.symbol}`)
    .join(' ');
  // RulesAndModesFixesTest.kt expects this same board from the same word list.
  assert.equal(letters, '2,0,D 7,0,C 2,1,I 3,1,N 4,1,S 5,1,O 6,1,F 7,1,A 8,1,R 2,2,G 7,2,R 2,3,S 6,3,D ' +
    '7,3,E 8,3,E 9,3,D 10,3,S 3,4,B 5,4,C 7,4,E 2,5,H 3,5,O 4,5,R 5,5,R 6,5,O 7,5,R 3,6,L 5,6,E 8,6,D 3,7,T 5,7,A 8,7,E 5,8,T 8,8,N 4,9,F 5,9,O 6,9,N 7,9,T 8,9,S 5,10,R 8,10,E');
});

test('A 5x5 match for four players deals everyone a full rack', () => {
  ensureEnglish();
  const res = j(api.startMode(JSON.stringify({
    gameMode: 'STANDARD', mode: 'PASS_AND_PLAY', playerCount: 4, language: 'en', boardSize: 5, seed: 3
  })));
  assert.equal(res.ok, true, res.error);
  assert.deepEqual(res.state.seats.map((s) => s.rackCount), [7, 7, 7, 7]);
});
