import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import zlib from 'node:zlib';

import './build/compileSync/wasmJs/main/productionExecutable/kotlin/competitive-words-wasm.mjs';

const api = globalThis.cwWasm;
const englishLexText = zlib
  .gunzipSync(fs.readFileSync('app/src/main/assets/lexicons/en-open.lex'))
  .toString('utf8');
const spanishLexText = zlib
  .gunzipSync(fs.readFileSync('app/src/main/assets/lexicons/es-starter.lex'))
  .toString('utf8');

test('Wasm bridge initializes catalog with presets, 16 languages, and 12 AI levels', () => {
  assert.ok(api, 'globalThis.cwWasm should be registered');
  const catalog = JSON.parse(api.init(2026));
  assert.equal(catalog.ok, true);
  assert.ok(catalog.presets.length >= 10);
  assert.equal(catalog.languages.length, 16);
  assert.equal(catalog.aiLevels.length, 12);
});

test('Wasm engine loads ranked English & Spanish lexicons and validates words', () => {
  const en = JSON.parse(api.loadLexicon('en', 'English (Open)', englishLexText));
  assert.equal(en.ok, true);
  assert.equal(en.languageCode, 'en');
  assert.ok(en.wordCount > 100000, `Expected >100k English words, got ${en.wordCount}`);
  assert.equal(en.hasRanks, true);

  const es = JSON.parse(api.loadLexicon('es', 'Español', spanishLexText));
  assert.equal(es.ok, true);
  assert.equal(es.languageCode, 'es');
  assert.ok(es.wordCount > 500);
});

test('Wasm engine plays a full human + AI turn cycle with hint, bag tracker, and tile inspection', () => {
  const started = JSON.parse(
    api.newMatch(
      JSON.stringify({
        mode: 'SOLO_AI',
        playerCount: 2,
        preset: 'CLASSIC',
        language: 'en',
        aiLevel: 6,
        aiStyle: 'BALANCED',
        playerName: 'Tester',
        seed: 42
      })
    )
  );
  assert.equal(started.ok, true);
  assert.equal(started.state.board.width, 15);
  assert.equal(started.state.board.height, 15);
  assert.equal(started.state.rack.length, 7);

  const lookupValid = JSON.parse(api.lookupWord('quartz'));
  assert.equal(lookupValid.valid, true);
  const lookupInvalid = JSON.parse(api.lookupWord('zzzqqqxxx'));
  assert.equal(lookupInvalid.valid, false);

  const hint = JSON.parse(api.suggestHint(1000));
  assert.equal(hint.ok, true);
  assert.equal(hint.found, true);
  assert.ok(hint.score > 0);
  assert.ok(hint.placements.length >= 2);

  const preview = JSON.parse(api.previewMove(JSON.stringify(hint.placements)));
  assert.equal(preview.ok, true);
  assert.equal(preview.valid, true);
  assert.equal(preview.totalScore, hint.score);
  assert.ok(preview.breakdowns.length >= 1);

  const played = JSON.parse(api.playMove(JSON.stringify(hint.placements)));
  assert.equal(played.ok, true);
  assert.equal(played.score, hint.score);
  assert.equal(played.state.activeIsAi, true);
  assert.equal(played.state.seats[0].score, hint.score);

  const aiTurn = JSON.parse(api.computeAiTurn(1200));
  assert.equal(aiTurn.ok, true);
  assert.equal(aiTurn.state.activeIsAi, false);
  assert.equal(aiTurn.state.turnNumber, 3);

  const bag = JSON.parse(api.getBagTracker());
  assert.equal(bag.ok, true);
  assert.ok(bag.totalUnseen > 0);
  assert.ok(bag.entries.length > 20);

  const first = hint.placements[0];
  const inspected = JSON.parse(api.inspectSquare(first.x, first.y));
  assert.equal(inspected.ok, true);
  assert.equal(inspected.hasTile, true);
  assert.equal(inspected.placedOnTurn, 1);
  assert.ok(inspected.words.length >= 1);

  const sorted = JSON.parse(api.sortRack('ALPHABETICAL'));
  assert.equal(sorted.ok, true);
  assert.equal(sorted.state.rack.length, 7);
});

test('Wasm engine supports Shifty Board and Torus Wrap presets plus Pass & Play', () => {
  const shifty = JSON.parse(
    api.newMatch(
      JSON.stringify({
        mode: 'PASS_AND_PLAY',
        playerCount: 2,
        preset: 'SHIFTY_BOARD',
        language: 'en',
        seed: 99
      })
    )
  );
  assert.equal(shifty.ok, true);
  assert.equal(shifty.state.shiftyEnabled, true);
  assert.ok(shifty.state.pendingShift, 'Shifty Board should schedule an initial shift');
  assert.equal(shifty.state.activeIsAi, false);

  const passed = JSON.parse(api.passTurn());
  assert.equal(passed.ok, true);
  assert.equal(passed.state.activeSeatIndex, 1);

  const torus = JSON.parse(
    api.newMatch(
      JSON.stringify({
        mode: 'SOLO_AI',
        preset: 'TORUS_WRAP',
        language: 'es',
        aiLevel: 4,
        seed: 7
      })
    )
  );
  assert.equal(torus.ok, true);
  assert.equal(torus.state.wrapH, true);
  assert.equal(torus.state.wrapV, true);
  assert.equal(torus.state.languageCode, 'es');
});
