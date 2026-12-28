// The browser game in other languages, in real Chrome: it follows the browser's language, the setting changes it at
// once and is remembered, and the screens most players see have no English left.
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

async function openGame(t, options) {
  const context = await browser.newContext(options);
  context.setDefaultTimeout(15000);
  const page = await context.newPage();
  const problems = [];
  const outcome = { passed: false };
  page.on('pageerror', (err) => problems.push(String(err.stack || err)));
  page.on('dialog', (dialog) => dialog.accept());
  t.after(async () => {
    if (!outcome.passed) await saveScreenshot(page, `language ${options.locale}`);
    await context.close();
  });
  await page.goto(site.url);
  await page.waitForFunction((lang) => document.documentElement.lang === lang, options.locale.split('-')[0]);
  return { page, problems, outcome };
}

const text = (page, selector) => page.locator(selector).first().innerText();

async function startGame(page) {
  await page.locator('#btn-home-new-game').click();
  await page.locator('#btn-quick-play').click();
  await page.waitForFunction(() => document.querySelectorAll('#board-grid .cell').length > 0
    && document.querySelectorAll('#rack-row .rack-tile').length === 7);
}

async function playHint(page) {
  await page.locator('#btn-pass:not([disabled])').waitFor();
  await page.locator('#btn-hint').click();
  await page.locator('#btn-play:not([disabled])').click();
  await page.locator('#btn-pass:not([disabled])').waitFor();
}

test('A Spanish browser gets the game in Spanish, from Home to a finished turn', { timeout: 90000 }, async (t) => {
  const { page, problems, outcome } = await openGame(t, { locale: 'es-ES' });
  assert.equal(await text(page, '.new-game-cta-title'), 'Nueva partida');
  for (const tab of ['daily', 'you', 'play']) await page.locator(`[data-home-tab="${tab}"]:visible`).first().click();
  await startGame(page);
  assert.match(await text(page, '#turn-counter'), /^Turno \d+$/);
  assert.match(await text(page, '#lesson-text'), /^Toca una ficha/);
  await playHint(page);
  await page.waitForFunction(() => document.querySelectorAll('#history-list > *').length >= 2);
  assert.match(await page.locator('#board-grid .cell.has-tile').first().getAttribute('aria-label'), /ficha [A-Z] \(\d+ pts\)/);

  await page.locator('#btn-match-menu').click();
  await page.locator('#btn-how-to-play').click();
  assert.match(await text(page, '#modal-how-to-play'), /Coloca fichas en una línea/);
  await page.keyboard.press('Escape');

  // Names stay as they are: languages in their own language with the English name beside it, a font, a ready-made board.
  const names = [/\((Spanish|French|German|Italian|Portuguese|Dutch|Polish|Swedish|Russian|Greek|Ukrainian|Mandarin|Cantonese)/, /^English$/, /^Atkinson Hyperlegible$/, /^\d+×\d+ .+ \([A-Z]{2}\)$/];
  const left = (await page.evaluate(() => window.cwUiLanguage.missing())).filter((m) => !names.some((name) => name.test(m)));
  assert.deepEqual(left, [], 'English texts without a translation');
  assert.deepEqual(problems, []);
  outcome.passed = true;
});

test('The App Language setting changes the page at once, both ways, and is remembered', { timeout: 90000 }, async (t) => {
  const { page, problems, outcome } = await openGame(t, { locale: 'en-US' });
  const language = (code) => page.waitForFunction((c) => document.documentElement.lang === c, code);
  await startGame(page);
  const choose = async (code) => {
    await page.evaluate((c) => {
      const select = document.getElementById('display-ui-language');
      select.value = c;
      select.dispatchEvent(new Event('change', { bubbles: true }));
    }, code);
    await language(code);
  };
  const english = await page.locator('body').innerText();
  const rack = await text(page, '#rack-row');
  await choose('de');
  assert.match(await text(page, '#turn-counter'), /^(Zug|Runde) \d+$/);
  await choose('ru');
  await choose('en');
  assert.equal(await page.locator('body').innerText(), english, 'Back in English, every text is as it was');
  await choose('zh');
  assert.equal(await text(page, '#btn-play'), '出牌');
  assert.equal(await text(page, '#rack-row'), rack, 'Tiles are never translated');
  await page.reload();
  await language('zh');
  assert.deepEqual(problems, []);
  outcome.passed = true;
});

for (const locale of ['de-DE', 'el-GR', 'ru-RU', 'pl-PL', 'zh-CN']) {
  test(`On a phone in ${locale}, the board, the rack and Play share one screen`, { timeout: 60000 }, async (t) => {
    const { page, problems, outcome } = await openGame(t, {
      locale, viewport: { width: 390, height: 740 }, hasTouch: true, isMobile: true
    });
    await startGame(page);
    await playHint(page);
    await page.locator('#btn-hint').click();
    await page.locator('#btn-play:not([disabled])').waitFor();
    const seen = await page.evaluate(() => ({
      pageWidth: document.documentElement.scrollWidth,
      ...Object.fromEntries(['board-viewport', 'rack-row', 'btn-play', 'btn-hint', 'btn-pass'].map((id) => {
        const { left, top, right, bottom } = document.getElementById(id).getBoundingClientRect();
        return [id, { left, top, right, bottom }];
      }))
    }));
    assert.ok(seen.pageWidth <= 390, JSON.stringify(seen));
    for (const [id, at] of Object.entries(seen)) {
      if (id === 'pageWidth') continue;
      assert.ok(at.left >= 0 && at.right <= 390.5 && at.top >= 0 && at.bottom <= 740.5, `${id}: ${JSON.stringify(seen)}`);
    }
    assert.deepEqual(problems, []);
    outcome.passed = true;
  });
}
