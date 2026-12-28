// Two people play a room in real Chrome, over a relay started on this machine: they join by invite link, play
// a game to its end, rematch, go back to the lobby and use the browser's Back button.
//
// The players press the same buttons a person would. Two things keep the game short and the same every time:
// each match gets a fixed seed, and the engine suggests the words.
//
// To run it, build the site with ./gradlew :web:wasmJsBrowserDistribution, then in this folder: npm ci && npm test.
// It needs Go and Chrome. CW_HEADED=1 shows the two windows.
import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';
import { launchChrome, saveScreenshot, startRelay, startSite } from './support.mjs';

const WAIT_MS = 15000;

let site;
let relay;
let browser;

before(async () => {
  // One at a time, so that whatever did start is stopped again when a later one fails.
  site = await startSite();
  relay = await startRelay();
  browser = await launchChrome();
}, { timeout: 120000 });

after(async () => {
  await browser?.close();
  relay?.stop();
  site?.stop();
});

/** Gives each match started on this page the next seed: 1, 2, 3… */
function useFixedSeeds() {
  let seed = 0;
  window.addEventListener('cw-wasm-ready', ({ detail: engine }) => {
    const startMode = engine.startMode;
    engine.startMode = (config) => startMode(JSON.stringify({ ...JSON.parse(config), seed: ++seed }));
  });
}

/** Keeps the page's connections where a test can end them, as a network does. */
function keepSockets() {
  window.testSockets = [];
  window.WebSocket = class extends window.WebSocket {
    constructor(...args) {
      super(...args);
      window.testSockets.push(this);
    }
  };
}

/** One person at their own browser: separate storage, and [device] for the screen size. */
async function openPlayer(name, device) {
  const context = await browser.newContext({ ...device, permissions: ['clipboard-read', 'clipboard-write'] });
  context.setDefaultTimeout(WAIT_MS);
  await context.addInitScript(useFixedSeeds);
  await context.addInitScript(keepSockets);
  const page = await context.newPage();
  const player = { name, page, problems: [], sockets: [], questions: [], answer: true };
  page.on('pageerror', (err) => player.problems.push(String(err.stack || err)));
  page.on('websocket', (socket) => player.sockets.push(socket.url()));
  page.on('dialog', async (dialog) => {
    player.questions.push(dialog.type() === 'beforeunload' ? 'beforeunload' : dialog.message());
    await (player.answer ? dialog.accept() : dialog.dismiss());
  });
  await page.goto(site.beforeUrl);
  return player;
}

const visible = (page, selector, hasText) => page.locator(selector, hasText ? { hasText } : {}).first()
  .waitFor({ state: 'visible' });
const gone = (page, selector) => page.locator(selector).first().waitFor({ state: 'hidden' });
const texts = (page, selector) => page.locator(selector).allInnerTexts();

const matchScreen = (page) => visible(page, '#screen-match');
const homeScreen = (page) => visible(page, '#screen-home');
const lobby = (page) => visible(page, '#mp-lobby-view');
const myTurn = (page) => page.locator('#btn-pass:not([disabled])').waitFor();

/**
 * The browser's Back button, with [layers] open above Home: the match and each window count one. The app adds the
 * history entry for a layer just after showing it. A script can press Back in between, but a person can't.
 */
async function pressBack(page, layers) {
  await page.waitForFunction((n) => window.history.state?.cwDepth === n, layers);
  await page.goBack();
}

/** The letters on the board, by square, once at least [count] are there. */
async function boardTiles(page, count) {
  await page.waitForFunction((n) => document.querySelectorAll('#board-grid .cell.has-tile').length >= n, count);
  return page.$$eval('#board-grid .cell.has-tile', (cells) => Object.fromEntries(
    cells.map((c) => [`${c.dataset.x},${c.dataset.y}`, c.querySelector('.tile-letter')?.textContent ?? c.textContent])
  ));
}

/** The engine's own state for one seat. The host's browser runs the engine for the whole room. */
const engineState = (host, seat) => host.page.evaluate((s) => JSON.parse(window.cwWasm.getStateForSeat(s)).state, seat);

/** The player whose turn it is places the engine's suggested word tile by tile, then presses Play. */
async function playSuggestedWord(player, host, seat) {
  const { page } = player;
  await myTurn(page);
  const before = await engineState(host, seat);
  const move = await host.page.evaluate(() => JSON.parse(window.cwWasm.suggestHint(900)));
  assert.ok(move.found && move.score > 0, `${player.name} has a word to play: ${JSON.stringify(move)}`);
  for (const { x, y, tileId, blank } of move.placements) {
    const tile = before.rack.find((t) => t.id === tileId);
    const letter = page.locator('.tile-letter').getByText(tile.isBlank ? '?' : tile.symbol, { exact: true });
    await page.locator('#rack-row .rack-tile:not(.placed-draft)').filter({ has: letter }).first().click();
    await page.locator(`#board-grid .cell[data-x="${x}"][data-y="${y}"]`).click();
    if (tile.isBlank) await page.locator('#blank-grid button').getByText(blank, { exact: true }).click();
  }
  await page.locator('#btn-play:not([disabled])').click();
  return { score: move.score, tileCount: before.board.tiles.length + move.placements.length };
}

async function pass(player) {
  await myTurn(player.page);
  await player.page.locator('#btn-pass').click();
  await player.page.locator('#btn-pass[disabled]').waitFor({ state: 'attached' });
}

async function gameOverText(player) {
  await visible(player.page, '#gameover-banner', 'Finished');
  return player.page.locator('#gameover-banner > span').innerText();
}

const bannerButton = (player, name) => player.page.locator('#gameover-banner').getByRole('button', { name, exact: true });

async function bothSeeNewGame(host, guest) {
  await Promise.all([host, guest].map(async ({ page }) => {
    await matchScreen(page);
    await gone(page, '#gameover-banner');
    await page.waitForFunction(() => document.querySelectorAll('#rack-row .rack-tile').length === 7);
    await page.waitForFunction(() => document.querySelectorAll('#board-grid .cell').length > 0
      && document.querySelectorAll('#board-grid .cell.has-tile').length === 0);
  }));
}

test('Two players in Chrome join a room, finish a game, rematch and go back to the lobby', { timeout: 180000 }, async (t) => {
  const host = await openPlayer('Hanna', { viewport: { width: 1280, height: 900 } });
  const guest = await openPlayer('Gus', { viewport: { width: 390, height: 844 }, hasTouch: true, isMobile: true });
  const players = [host, guest];

  // Each step needs the one before it, so the first failure skips the rest.
  let failed = false;
  const step = (name, run) => t.test(name, { skip: failed && 'an earlier step failed' }, async () => {
    try {
      await run();
      for (const { name: who, problems } of players) assert.deepEqual(problems, [], `Errors on ${who}'s page`);
    } catch (err) {
      failed = true;
      await Promise.all(players.map((p) => saveScreenshot(p.page, `${name} - ${p.name}`.replace(/[^\w -]/g, ''))));
      throw err;
    }
  });

  await step('The host creates a room and the guest joins with the invite link', async () => {
    const { page } = host;
    await page.goto(site.url);
    await page.locator('#btn-home-play-friends').click();
    await page.locator('#mp-display-name').fill(host.name);
    await page.locator('#mp-relay-url').fill(relay.url);
    await page.locator('#btn-mp-host').click();
    await lobby(page);
    const code = await page.locator('#mp-lobby-code').innerText();
    assert.match(code, /^[A-Z0-9]{6}$/);
    assert.equal(await page.locator('#btn-mp-start').isDisabled(), true, 'Nobody to play with yet');

    await page.locator('#btn-mp-copy-link').click();
    const link = await page.evaluate(() => navigator.clipboard.readText());
    assert.ok(link.startsWith(site.url), link);
    await guest.page.goto(link);
    await visible(guest.page, '#mp-setup-view');
    assert.equal(await guest.page.locator('#mp-join-code').inputValue(), code);
    await guest.page.locator('#mp-display-name').fill(guest.name);
    await guest.page.locator('#btn-mp-join').click();

    for (const p of players) {
      await visible(p.page, '#mp-roster-list', guest.name);
      assert.match((await texts(p.page, '#mp-roster-list .mp-seat-row')).join('\n'), /Seat 1: Hanna[^]*Seat 2: Gus/);
      await visible(p.page, '#mp-security-row', 'Safety Code');
    }
    const [hostRow, guestRow] = await Promise.all(players.map((p) => p.page.locator('#mp-security-row').innerText()));
    assert.equal(guestRow, hostRow, 'Both players see the same safety code');
    for (const p of players) assert.deepEqual([...new Set(p.sockets)], [relay.url], 'Only the local relay is used');
  });

  await step('Both players get the game, each with their own tiles', async () => {
    await guest.page.locator('#btn-mp-ready').click();
    await host.page.locator('#mp-roster-list .mp-seat-row', { hasText: guest.name }).getByText('Ready', { exact: true }).waitFor();
    await host.page.locator('#btn-mp-start').click();
    await bothSeeNewGame(host, guest);
    for (const [seat, p] of players.entries()) {
      const { rack } = await engineState(host, seat);
      assert.deepEqual(await texts(p.page, '#rack-row .tile-letter'), rack.map((tile) => (tile.isBlank ? '?' : tile.symbol)));
    }
  });

  let hostScore;
  let guestScore;
  await step('Words and scores played on one screen appear on the other', async () => {
    const first = await playSuggestedWord(host, host, 0);
    hostScore = first.score;
    assert.deepEqual(await boardTiles(guest.page, first.tileCount), await boardTiles(host.page, first.tileCount));

    const second = await playSuggestedWord(guest, host, 1);
    guestScore = second.score;
    assert.deepEqual(await boardTiles(host.page, second.tileCount), await boardTiles(guest.page, second.tileCount));
    await myTurn(host.page);
    for (const { page } of players) {
      const cards = await texts(page, '#scoreboard .seat-card');
      assert.match(cards[0], new RegExp(`Hanna[^]*\\b${hostScore}\\b`));
      assert.match(cards[1], new RegExp(`Gus[^]*\\b${guestScore}\\b`));
    }
  });

  await step('A lost connection comes back by itself and the game goes on', async () => {
    const { page } = guest;
    const sockets = guest.sockets.length;
    await page.context().setOffline(true);
    await page.evaluate(() => window.testSockets.forEach((socket) => socket.close()));
    await visible(page, '#mp-status-pill', 'Reconnecting');
    await visible(page, '#preview-text', 'Connection lost');
    await page.context().setOffline(false);
    await visible(page, '#mp-status-pill', 'Seat 2');
    assert.ok(guest.sockets.length > sockets);
    await pass(host);
    await pass(guest);
    await myTurn(host.page);
  });

  await step('The host reloads the page and the same game goes on for both', async () => {
    const { page } = host;
    const code = await page.locator('#mp-panel-code').innerText();
    const before = await boardTiles(page, 1);
    const { rack, seats } = await engineState(host, 0);
    await page.reload();
    assert.equal(host.questions.pop(), 'beforeunload');
    await matchScreen(page);
    await visible(page, '#mp-status-pill', `Room ${code} · Host`);
    assert.deepEqual(await boardTiles(page, 1), before);
    const after = await engineState(host, 0);
    assert.deepEqual(after.rack, rack);
    assert.deepEqual(after.seats.map((s) => s.score), seats.map((s) => s.score));
    await visible(guest.page, '#mp-status-pill', 'Seat 2');
    const { tileCount } = await playSuggestedWord(host, host, 0);
    assert.deepEqual(await boardTiles(guest.page, tileCount), await boardTiles(page, tileCount));
  });

  await step('A guest who reloads the page is back in their seat', async () => {
    const { page } = guest;
    await page.reload();
    assert.equal(guest.questions.pop(), 'beforeunload');
    await matchScreen(page);
    await visible(page, '#mp-status-pill', 'Seat 2');
    const { tileCount } = await playSuggestedWord(guest, host, 1);
    assert.deepEqual(await boardTiles(host.page, tileCount), await boardTiles(page, tileCount));
  });

  await step('Back closes the open window, then goes Home, and the game goes on without the player', async () => {
    const { page } = guest;
    await page.locator('#btn-match-menu').click();
    await page.locator('#btn-display').click();
    await visible(page, '#modal-display');
    await pressBack(page, 2);
    await gone(page, '#modal-display');
    await matchScreen(page);

    await pressBack(page, 1);
    await homeScreen(page);
    await pass(host);
    await visible(page, '#home-resume-badge', /Your Turn/i);
    await page.locator('#btn-home-resume').click();
    await matchScreen(page);
    await myTurn(page);
    assert.deepEqual(guest.questions, [], 'Going Home and back asks nothing');
  });

  await step('The game ends on both screens with the same result', async () => {
    // The host has passed once. Two passes each in a row end the game.
    await pass(guest);
    await pass(host);
    await myTurn(guest.page);
    await guest.page.locator('#btn-pass').click();
    const [hostResult, guestResult] = await Promise.all(players.map(gameOverText));
    assert.equal(guestResult, hostResult);
    const { seats } = await engineState(host, 0);
    const winner = [...seats].sort((a, b) => b.score - a.score)[0];
    assert.ok(hostResult.includes(`${winner.displayName} wins (${winner.score} pts)`), hostResult);
    assert.equal(await bannerButton(guest, 'Play Again').count(), 0, 'Play Again would take the guest out of the room');
  });

  await step('The host starts a rematch and the guest is in it', async () => {
    await bannerButton(host, 'Rematch Room').click();
    await bothSeeNewGame(host, guest);
    const { score, tileCount } = await playSuggestedWord(host, host, 0);
    assert.deepEqual(await boardTiles(guest.page, tileCount), await boardTiles(host.page, tileCount));
    assert.ok(score > 0);

    // Resigning is the short way to the end of this one.
    await myTurn(guest.page);
    await guest.page.locator('#btn-match-menu').click();
    await guest.page.locator('#btn-resign').click();
    const [hostResult, guestResult] = await Promise.all(players.map(gameOverText));
    assert.equal(guestResult, hostResult);
    assert.match(hostResult, /Hanna wins/);
    assert.equal(guest.questions.length, 1);
    assert.match(guest.questions.pop(), /resign/i);
  });

  await step('The host takes both players back to the lobby, where Back only closes the window', async () => {
    await bannerButton(host, 'Back to Lobby').click();
    await Promise.all(players.map(({ page }) => lobby(page)));
    await pressBack(guest.page, 2);
    await gone(guest.page, '#mp-lobby-view');
    await gameOverText(guest);
    await bannerButton(guest, 'Room Lobby').click();
    await lobby(guest.page);

    await host.page.locator('#btn-mp-start').click();
    await bothSeeNewGame(host, guest);
  });

  await step('Back asks before it takes a player out of a live room', async () => {
    const { page } = guest;
    await pressBack(page, 1);
    await homeScreen(page);
    guest.answer = false;
    await page.waitForFunction(() => window.history.state?.cwDepth === 0);
    const asked = page.waitForEvent('dialog');
    await page.evaluate(() => { window.history.back(); });
    await asked;
    assert.deepEqual(guest.questions, ['beforeunload']);
    assert.ok(page.url().startsWith(site.url), 'Staying keeps the page');
    await page.locator('#btn-home-resume').click();
    await matchScreen(page);
    await pass(host);
    await myTurn(page);

    guest.answer = true;
    await pressBack(page, 1);
    await homeScreen(page);
    await pressBack(page, 0);
    assert.equal(page.url(), site.beforeUrl);
    await visible(host.page, '#mp-chat-list', 'Gus disconnected.');
  });
});
