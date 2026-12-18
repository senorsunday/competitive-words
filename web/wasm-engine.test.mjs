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
  assert.equal(catalog.boardSizes.length, 4);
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
    const decayTick = j(api.tickSession(1000));
    assert.equal(decayTick.ok, true);
  }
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
  const shifted = j(api.applySeatAction(0, JSON.stringify({ type: 'GRIDLOCK_SHIFT', axis: 'ROW', index: 0, delta: 1 })));
  assert.equal(shifted.ok, true);
  assert.equal(shifted.state.gridlock.shiftsUsed, 1);
  const undone = j(api.applySeatAction(0, JSON.stringify({ type: 'UNDO' })));
  assert.equal(undone.ok, true);
  assert.equal(undone.state.gridlock.shiftsUsed, 0);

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
        rooms.set(code, new Map([[env.peerId, this]]));
        this._deliver({ type: 'room_created', room: code, peerId: env.peerId, hostToken: 'tok-1', peers: [env.peerId] });
      } else if (env.type === 'join_room') {
        const peersMap = rooms.get(env.room);
        if (!peersMap) {
          this._deliver({ type: 'error', error: 'room not found' });
          return;
        }
        this._room = env.room;
        this._peerId = env.peerId;
        const existing = Array.from(peersMap.keys());
        peersMap.set(env.peerId, this);
        this._deliver({ type: 'room_joined', room: env.room, peerId: env.peerId, peers: [...existing, env.peerId] });
        for (const [pid, sock] of peersMap) {
          if (pid !== env.peerId) sock._deliver({ type: 'peer_joined', room: env.room, peerId: env.peerId });
        }
      } else if (env.type === 'relay') {
        const peersMap = rooms.get(env.room);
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
        rooms.get(this._room).delete(this._peerId);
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
