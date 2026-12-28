// The match screen on phone-sized windows in real Chrome: the board, the rack and Play share one screen, and only
// the board pans and zooms.
//
// Run it the same way as two-player-room.test.mjs. It needs no relay.
import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';
import { launchChrome, saveScreenshot, startSite } from './support.mjs';

let site;
let browser;

before(async () => {
  site = await startSite();
  browser = await launchChrome();
}, { timeout: 120000 });

after(async () => {
  await browser?.close();
  site?.stop();
});

async function startGame(t, viewport, launch = (page) => page.locator('#btn-quick-play').click()) {
  const context = await browser.newContext({ viewport, hasTouch: true, isMobile: true });
  context.setDefaultTimeout(15000);
  const page = await context.newPage();
  const problems = [];
  const outcome = { passed: false };
  page.on('pageerror', (err) => problems.push(String(err.stack || err)));
  t.after(async () => {
    if (!outcome.passed) await saveScreenshot(page, `phone ${viewport.width}x${viewport.height}`);
    await context.close();
  });
  await page.goto(site.url);
  await page.locator('#btn-home-new-game').click();
  await launch(page);
  await page.waitForFunction(() => document.querySelectorAll('#board-grid .cell').length > 0
    && document.querySelectorAll('#rack-row .rack-tile').length > 0);
  return { page, problems, outcome };
}

const box = (page, selector) => page.locator(selector).first().evaluate((node) => {
  const { left, top, right, bottom, width, height } = node.getBoundingClientRect();
  return { left, top, right, bottom, width, height };
});

const layout = (page) => page.evaluate(() => {
  const rect = (id) => {
    const r = document.getElementById(id).getBoundingClientRect();
    return { left: Math.round(r.left), top: Math.round(r.top), right: Math.round(r.right), bottom: Math.round(r.bottom) };
  };
  return {
    window: { width: window.innerWidth, height: window.innerHeight },
    pageWidth: document.documentElement.scrollWidth,
    pageScroll: window.scrollY,
    pageScale: window.visualViewport.scale,
    cell: Math.round(document.querySelector('#board-grid .cell').getBoundingClientRect().width * 10) / 10,
    scores: rect('scoreboard'),
    view: rect('board-viewport'),
    board: rect('board-grid'),
    rack: rect('rack-row'),
    play: rect('btn-play')
  };
});

/** Moves two fingers apart (or together) across the middle of the board. */
async function pinch(page, from, to) {
  const view = await box(page, '#board-viewport');
  const x = view.left + view.width / 2;
  const y = view.top + view.height / 2;
  const cdp = await page.context().newCDPSession(page);
  const fingers = (gap) => [{ x: x - gap / 2, y, id: 0 }, { x: x + gap / 2, y, id: 1 }];
  await cdp.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: fingers(from) });
  for (let i = 1; i <= 8; i++) {
    await cdp.send('Input.dispatchTouchEvent', { type: 'touchMove', touchPoints: fingers(from + ((to - from) * i) / 8) });
    await page.waitForTimeout(20);
  }
  await cdp.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
  await page.waitForTimeout(60);
}

for (const [name, viewport] of [
  ['A tall phone', { width: 390, height: 740 }],
  ['A phone with the browser bars showing', { width: 390, height: 664 }],
  ['A small phone', { width: 360, height: 640 }],
  ['A phone on its side', { width: 844, height: 390 }]
]) {
  test(`${name}: the whole board, the rack and Play are on one screen`, { timeout: 60000 }, async (t) => {
    const { page, problems, outcome } = await startGame(t, viewport);
    const at = await layout(page);
    t.diagnostic(JSON.stringify(at));
    assert.equal(at.pageScroll, 0);
    assert.ok(at.pageWidth <= at.window.width, 'Nothing sticks out sideways');
    for (const part of ['scores', 'board', 'rack', 'play']) {
      const r = at[part];
      assert.ok(r.top >= 0 && r.left >= 0 && r.right <= at.window.width && r.bottom <= at.window.height, `${part} is on screen`);
    }
    if (viewport.width < viewport.height) assert.ok(at.board.bottom <= at.rack.top, 'The rack does not cover the board');
    assert.ok(at.cell >= 14, `Squares are ${at.cell}px`);
    const tiles = await page.$$eval('#rack-row .rack-tile', (nodes) => nodes.map((n) => n.getBoundingClientRect()).map((r) => [r.top, r.width]));
    assert.equal(new Set(tiles.map(([top]) => Math.round(top))).size, 1, 'The rack is one row');
    assert.ok(tiles.every(([, width]) => width >= 32), `Rack tiles are ${tiles[0][1]}px wide`);
    assert.deepEqual(problems, []);
    outcome.passed = true;
  });
}

test('With hardly any room the board opens zoomed in, and the rack and Play stay on screen', { timeout: 60000 }, async (t) => {
  const { page, problems, outcome } = await startGame(t, { width: 360, height: 540 });
  const at = await layout(page);
  t.diagnostic(JSON.stringify(at));
  assert.ok(at.cell >= 20, `Squares are ${at.cell}px`);
  assert.ok(at.view.bottom <= at.rack.top && at.play.bottom <= at.window.height);
  assert.deepEqual(problems, []);
  outcome.passed = true;
});

for (const [name, viewport] of [
  ['A phone', { width: 390, height: 664 }],
  ['A phone on its side', { width: 844, height: 390 }]
]) {
  test(`${name}: a first game's tips take turns with the message line, and the board stays as it is`, { timeout: 60000 }, async (t) => {
    const { page, problems, outcome } = await startGame(t, viewport);
    const shows = async () => [await page.locator('#lesson-card').isVisible(), await page.locator('#preview-bar').isVisible()];
    const start = await layout(page);
    t.diagnostic(JSON.stringify(start));
    assert.deepEqual(await shows(), [true, false], 'The tip stands in for the message line');

    await page.locator('#btn-hint').tap();
    await page.waitForFunction(() => !document.getElementById('btn-play').disabled);
    assert.deepEqual(await shows(), [false, true], 'A word on the board shows its points');
    const placed = await layout(page);
    assert.equal(placed.cell, start.cell, 'The board did not change size');
    assert.ok(placed.play.bottom <= placed.window.height);

    await page.locator('#btn-recall').tap();
    assert.deepEqual(await shows(), [true, false], 'The tip is back');
    await page.locator('#btn-lesson-skip').tap();
    assert.deepEqual(await shows(), [false, true], 'Skip leaves the message line');
    const after = await layout(page);
    assert.ok(after.cell >= start.cell && after.play.bottom <= after.window.height);
    assert.deepEqual(problems, []);
    outcome.passed = true;
  });
}

test('Two fingers zoom the board and nothing else, and one finger moves it', { timeout: 60000 }, async (t) => {
  const { page, problems, outcome } = await startGame(t, { width: 390, height: 664 });
  const start = await layout(page);
  await pinch(page, 80, 200);
  const zoomed = await layout(page);
  t.diagnostic(JSON.stringify(zoomed));
  assert.ok(zoomed.cell > start.cell * 1.6, `Squares grew from ${start.cell} to ${zoomed.cell}px`);
  assert.equal(zoomed.pageScale, 1, 'The page itself did not zoom');
  assert.deepEqual(zoomed.rack, start.rack, 'The rack stays where it was');
  assert.deepEqual(zoomed.play, start.play);

  // The square in the middle of the board stays under the fingers.
  const middle = await box(page, '#board-grid .cell[data-x="7"][data-y="7"]');
  const view = await box(page, '#board-viewport');
  assert.ok(Math.abs(middle.left + middle.width / 2 - (view.left + view.width / 2)) < 12);
  assert.ok(Math.abs(middle.top + middle.height / 2 - (view.top + view.height / 2)) < 12);

  // Drawing the board again, as every tap does, must not move it.
  const scroll = () => page.locator('#board-viewport').evaluate((v) => [Math.round(v.scrollLeft), Math.round(v.scrollTop)]);
  const before = await scroll();
  await page.locator('#rack-row .rack-tile').first().tap();
  await page.locator('#board-grid .cell[data-x="7"][data-y="7"]').tap();
  await page.locator('#board-grid .cell.has-tile, #modal-blank:not(.hidden)').first().waitFor();
  const placed = await scroll();
  assert.ok(Math.abs(placed[0] - before[0]) <= zoomed.cell && Math.abs(placed[1] - before[1]) <= zoomed.cell, `${before} to ${placed}`);

  await pinch(page, 220, 40);
  const out = await layout(page);
  assert.equal(out.cell, start.cell, 'Pinching in shows the whole board again');
  assert.equal(out.pageScale, 1);
  assert.deepEqual(problems, []);
  outcome.passed = true;
});

test('The zoom buttons work, and a large board opens zoomed in on the start', { timeout: 60000 }, async (t) => {
  const { page, problems, outcome } = await startGame(t, { width: 390, height: 664 });
  const start = await layout(page);
  assert.equal(await page.locator('#btn-zoom-out').isDisabled(), true);
  await page.locator('#btn-zoom-in').tap();
  assert.ok((await layout(page)).cell > start.cell * 1.2);
  await page.locator('#btn-zoom-out').tap();
  assert.equal((await layout(page)).cell, start.cell);

  await page.evaluate(() => {
    const engine = window.cwWasm;
    const { startMode } = engine;
    engine.startMode = (config) => startMode(JSON.stringify({ ...JSON.parse(config), preset: 'MEGA_25' }));
  });
  await page.locator('#btn-back-home').tap();
  await page.locator('#btn-home-new-game').tap();
  await page.locator('#btn-quick-play').tap();
  await page.waitForFunction(() => document.querySelectorAll('#board-grid .cell').length === 25 * 25);
  const big = await layout(page);
  t.diagnostic(JSON.stringify(big));
  assert.ok(big.cell >= 20, `Squares are ${big.cell}px`);
  const center = await box(page, '#board-grid .cell[data-x="12"][data-y="12"]');
  assert.ok(center.left >= big.view.left && center.right <= big.view.right && center.top >= big.view.top && center.bottom <= big.view.bottom,
    'The start is in view');
  assert.deepEqual(problems, []);
  outcome.passed = true;
});
