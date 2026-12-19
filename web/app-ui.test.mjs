import assert from 'node:assert/strict';
import fs from 'node:fs';
import { createRequire } from 'node:module';
import test from 'node:test';
import vm from 'node:vm';

import './build/compileSync/wasmJs/main/productionExecutable/kotlin/competitive-words-wasm.mjs';

const require = createRequire(import.meta.url);
const { CwMultiplayerManager } = require('./src/wasmJsMain/resources/multiplayer.js');
const indexHtml = fs.readFileSync('web/src/wasmJsMain/resources/index.html', 'utf8');
const appJsSource = fs.readFileSync('web/src/wasmJsMain/resources/app.js', 'utf8');

class FakeClassList {
  constructor(initial = '') {
    this._set = new Set(String(initial).split(/\s+/).filter(Boolean));
  }
  add(...names) { names.forEach((n) => n && this._set.add(n)); }
  remove(...names) { names.forEach((n) => this._set.delete(n)); }
  toggle(name, force) {
    if (force === undefined) {
      if (this._set.has(name)) { this._set.delete(name); return false; }
      this._set.add(name); return true;
    }
    if (force) this._set.add(name);
    else this._set.delete(name);
    return Boolean(force);
  }
  contains(name) { return this._set.has(name); }
  toString() { return Array.from(this._set).join(' '); }
}

class FakeStyle {
  constructor() { this._props = new Map(); }
  setProperty(k, v) { this._props.set(k, String(v)); }
  getPropertyValue(k) { return this._props.get(k) || ''; }
}

class FakeElement {
  constructor(tagName = 'div', id = '', classes = '', attrs = {}) {
    this.tagName = tagName.toUpperCase();
    this.id = id;
    this.classList = new FakeClassList(classes);
    this.dataset = {};
    this.style = new FakeStyle();
    this.children = [];
    this.attributes = { ...attrs };
    this.listeners = new Map();
    this.value = attrs.value ?? '';
    this.checked = false;
    this.disabled = Boolean(attrs.disabled);
    this.type = attrs.type ?? '';
    this._textContent = '';
    this._innerHTML = '';
    this.parentNode = null;
    for (const [k, v] of Object.entries(attrs)) {
      if (k.startsWith('data-')) {
        const camel = k.slice(5).replace(/-([a-z])/g, (_, c) => c.toUpperCase());
        this.dataset[camel] = v;
      }
    }
  }
  get className() { return this.classList.toString(); }
  set className(val) { this.classList = new FakeClassList(val); }
  get textContent() {
    if (this.children.length === 0) return this._textContent;
    return this._textContent + this.children.map((c) => c.textContent).join('');
  }
  set textContent(v) {
    this._textContent = String(v ?? '');
    this.children = [];
  }
  get innerHTML() { return this._innerHTML; }
  set innerHTML(v) {
    this._innerHTML = String(v ?? '');
    this._textContent = '';
    this.children = [];
  }
  appendChild(child) {
    child.parentNode = this;
    this.children.push(child);
    if (this.tagName === 'SELECT' && !this.value && child.value) {
      this.value = child.value;
    }
    return child;
  }
  append(...nodes) { nodes.forEach((n) => { if (typeof n === 'object') this.appendChild(n); }); }
  replaceChildren(...nodes) { this.children = []; this._textContent = ''; this.append(...nodes); }
  setAttribute(k, v) {
    this.attributes[k] = String(v);
    if (k === 'id') this.id = String(v);
    if (k.startsWith('data-')) {
      const camel = k.slice(5).replace(/-([a-z])/g, (_, c) => c.toUpperCase());
      this.dataset[camel] = String(v);
    }
  }
  getAttribute(k) { return this.attributes[k] ?? null; }
  removeAttribute(k) {
    delete this.attributes[k];
    if (k.startsWith('data-')) {
      const camel = k.slice(5).replace(/-([a-z])/g, (_, c) => c.toUpperCase());
      delete this.dataset[camel];
    }
  }
  contains(other) {
    if (other === this) return true;
    return this.children.some((c) => c.contains(other));
  }
  addEventListener(type, fn) {
    if (!this.listeners.has(type)) this.listeners.set(type, []);
    this.listeners.get(type).push(fn);
  }
  dispatchEvent(ev) {
    const fns = this.listeners.get(ev.type) || [];
    for (const fn of fns) fn(ev);
  }
  click() {
    this.dispatchEvent({
      type: 'click',
      target: this,
      currentTarget: this,
      preventDefault() {},
      stopPropagation() {}
    });
  }
  focus() {}
  scrollIntoView() {}
  closest() { return null; }
  querySelectorAll(sel) {
    const out = [];
    const visit = (node) => {
      for (const c of node.children) {
        if (matchesSimpleSelector(c, sel)) out.push(c);
        visit(c);
      }
    };
    visit(this);
    return out;
  }
  querySelector(sel) { return this.querySelectorAll(sel)[0] || null; }
}

function matchesSimpleSelector(node, sel) {
  const trimmed = sel.trim();
  if (trimmed.includes(' ')) {
    const parts = trimmed.split(/\s+/);
    const leaf = parts[parts.length - 1];
    return matchesSimpleSelector(node, leaf);
  }
  if (trimmed.startsWith('[') && trimmed.endsWith(']')) {
    const inner = trimmed.slice(1, -1);
    const eqIdx = inner.indexOf('=');
    if (eqIdx === -1) return Object.prototype.hasOwnProperty.call(node.attributes, inner);
    const key = inner.slice(0, eqIdx).trim();
    const val = inner.slice(eqIdx + 1).trim().replace(/^["']|["']$/g, '');
    return node.attributes[key] === val;
  }
  if (trimmed.startsWith('.')) return node.classList.contains(trimmed.slice(1));
  if (trimmed.startsWith('#')) return node.id === trimmed.slice(1);
  return node.tagName.toLowerCase() === trimmed.toLowerCase();
}

function buildDomFromIndexHtml(searchQuery = '') {
  const byId = new Map();
  const allElements = [];
  const docElement = new FakeElement('html', '', '', { 'data-theme': 'dark' });
  const body = new FakeElement('body');

  // Extract all interactive/structured elements from index.html
  const tagRegex = /<([a-zA-Z0-9]+)([^>]*)>/g;
  let match;
  while ((match = tagRegex.exec(indexHtml)) !== null) {
    const tag = match[1].toLowerCase();
    const rawAttrs = match[2];
    const attrs = {};
    const attrRegex = /([a-zA-Z0-9:-]+)(?:="([^"]*)")?/g;
    let am;
    while ((am = attrRegex.exec(rawAttrs)) !== null) {
      attrs[am[1]] = am[2] !== undefined ? am[2] : 'true';
    }
    const keep = Boolean(
      attrs.id ||
      attrs['data-home-tab'] ||
      attrs['data-ai-band'] ||
      attrs['data-launch-mode'] ||
      attrs['data-quick-launch'] ||
      (attrs.class && (
        attrs.class.includes('modal-close') ||
        attrs.class.includes('modal-backdrop') ||
        attrs.class.includes('m3-seg-btn')
      ))
    );
    if (keep) {
      const elem = new FakeElement(tag, attrs.id || '', attrs.class || '', attrs);
      if (attrs.id) byId.set(attrs.id, elem);
      allElements.push(elem);
      body.appendChild(elem);
    }
  }
  // Ensure default select values match index.html defaults
  if (byId.has('cfg-mode')) byId.get('cfg-mode').value = 'SOLO_AI';
  if (byId.has('cfg-players')) byId.get('cfg-players').value = '2';
  if (byId.has('cfg-theme-rack')) byId.get('cfg-theme-rack').value = '7';
  if (byId.has('cfg-ai-level')) byId.get('cfg-ai-level').value = '5';
  if (byId.has('cfg-coop-target')) byId.get('cfg-coop-target').value = '400';

  const storage = new Map();
  const localStorage = {
    getItem: (k) => (storage.has(k) ? storage.get(k) : null),
    setItem: (k, v) => storage.set(k, String(v)),
    removeItem: (k) => storage.delete(k)
  };

  const document = {
    documentElement: docElement,
    body,
    getElementById: (id) => byId.get(id) || null,
    createElement: (tag) => new FakeElement(tag),
    createDocumentFragment: () => new FakeElement('fragment'),
    querySelectorAll: (sel) => allElements.filter((e) => matchesSimpleSelector(e, sel)),
    querySelector: (sel) => allElements.find((e) => matchesSimpleSelector(e, sel)) || null,
    addEventListener: () => {}
  };

  const windowListeners = new Map();
  const win = {
    document,
    localStorage,
    cwWasm: globalThis.cwWasm,
    CwMultiplayerManager,
    location: {
      href: `https://senorsunday.github.io/competitive-words/${searchQuery}`,
      origin: 'https://senorsunday.github.io',
      pathname: '/competitive-words/',
      search: searchQuery
    },
    navigator: { clipboard: { writeText: async () => {} } },
    addEventListener: (type, fn) => {
      if (!windowListeners.has(type)) windowListeners.set(type, []);
      windowListeners.get(type).push(fn);
    },
    dispatchEvent: (ev) => {
      for (const fn of windowListeners.get(ev.type) || []) fn(ev);
    },
    confirm: () => true,
    setTimeout,
    clearTimeout,
    setInterval,
    clearInterval
  };
  win.window = win;
  win.self = win;
  win.globalThis = win;

  const fetchedUrls = [];
  const fetchMock = async (url) => {
    const u = String(url);
    fetchedUrls.push(u);
    if (u === 'lexicons/manifest.json') {
      return new Response(JSON.stringify({ version: 1, packs: [] }), {
        status: 200,
        headers: { 'content-type': 'application/json' }
      });
    }
    if (u.startsWith('lexicons/bundled/')) {
      const name = u.slice('lexicons/bundled/'.length);
      const diskPath = `app/src/main/assets/lexicons/${name}`;
      if (fs.existsSync(diskPath)) {
        const bytes = fs.readFileSync(diskPath);
        return new Response(bytes, { status: 200, headers: { 'content-type': 'application/octet-stream' } });
      }
    }
    return new Response('Not found', { status: 404 });
  };

  const sandbox = {
    ...win,
    fetch: fetchMock,
    Response,
    URL,
    URLSearchParams,
    DecompressionStream,
    TextDecoder,
    TextEncoder,
    Uint8Array,
    ArrayBuffer,
    Map,
    Set,
    Promise,
    Date,
    Math,
    JSON,
    console
  };

  return { sandbox, byId, document, localStorage, fetchedUrls };
}

test('app.js boots onto Android-matched Home screen (4 tabs, Quick Play, AI Ladder, Resume), launches Standard match, and wires Display, Dictionary & Hint', async () => {
  const { sandbox, byId, document, localStorage, fetchedUrls } = buildDomFromIndexHtml('');
  vm.runInNewContext(appJsSource, sandbox, { filename: 'app.js' });

  // Wait for async manifest + pre-warmed English lexicon fetch
  for (let i = 0; i < 60; i++) {
    if (fetchedUrls.includes('lexicons/bundled/en-open.lex')) break;
    await new Promise((r) => setTimeout(r, 25));
  }

  // 1. Lexicon manifest & bundled gzipped English lexicon were fetched and loaded
  assert.equal(fetchedUrls.includes('lexicons/manifest.json'), true);
  assert.equal(fetchedUrls.includes('lexicons/bundled/en-open.lex'), true);

  // 1b. Android-matched Home screen is shown first with Play tab active, AI Ladder populated, and 4-tab switching working
  assert.equal(byId.get('screen-home').classList.contains('hidden'), false);
  assert.equal(byId.get('screen-match').classList.contains('hidden'), true);
  assert.equal(byId.get('home-tab-play').classList.contains('hidden'), false);
  assert.equal(byId.get('home-ladder-grid').children.length, 12);
  assert.ok(byId.get('home-preset-strip').children.length >= 3);
  assert.ok(byId.get('home-rulesets-list').children.length >= 3);

  // Switch Home tab to Compete, Progress, Tools, and back to Play
  document.querySelector('[data-home-tab="compete"]').click();
  assert.equal(byId.get('home-tab-compete').classList.contains('hidden'), false);
  assert.equal(byId.get('home-tab-play').classList.contains('hidden'), true);
  document.querySelector('[data-home-tab="tools"]').click();
  assert.equal(byId.get('home-tab-tools').classList.contains('hidden'), false);
  document.querySelector('[data-home-tab="play"]').click();
  assert.equal(byId.get('home-tab-play').classList.contains('hidden'), false);

  // Switch Computer Skill band to Hard (Level 8)
  document.querySelector('[data-ai-band="HARD"]').click();
  assert.match(byId.get('quick-play-cta-label').textContent, /Hard/);

  // 2. Unified Android Material 3 & BoardPaletteTokens applied to CSS custom properties
  assert.equal(document.documentElement.style.getPropertyValue('--bonus-tw'), '#9a2b00');
  assert.equal(document.documentElement.style.getPropertyValue('--primary'), '#8cd3ff');
  assert.equal(document.documentElement.style.getPropertyValue('--primary-container'), '#003b59');
  assert.equal(document.documentElement.style.getPropertyValue('--tile-draft-face'), '#ffe066');
  assert.equal(document.documentElement.style.getPropertyValue('--tile-last-face'), '#ddf2ff');
  assert.equal(document.documentElement.style.getPropertyValue('--cursor-inner'), '#ffea00');
  assert.match(document.documentElement.style.getPropertyValue('--font-display'), /Fraunces/);
  assert.match(document.documentElement.style.getPropertyValue('--font-body'), /Plus Jakarta Sans/);
  assert.ok(document.documentElement.style.getPropertyValue('--bg').startsWith('#'));

  // 3. Tap Quick Play -> transitions to Match Screen with 15x15 Standard board & 7-tile rack (no Classic wording or center star)
  byId.get('btn-quick-play').click();
  for (let i = 0; i < 40; i++) {
    if (byId.get('board-grid').children.length === 225 && byId.get('rack-row').children.length === 7) break;
    await new Promise((r) => setTimeout(r, 25));
  }
  assert.equal(byId.get('screen-home').classList.contains('hidden'), true);
  assert.equal(byId.get('screen-match').classList.contains('hidden'), false);
  assert.equal(byId.get('board-grid').children.length, 225);
  assert.equal(byId.get('rack-row').children.length, 7);
  assert.equal(byId.get('board-grid').classList.contains('hidden'), false);
  assert.equal(/classic/i.test(byId.get('active-ruleset-pill').textContent), false);
  assert.equal(/classic/i.test(byId.get('mode-cards-grid').textContent), false);
  assert.equal(/classic/i.test(byId.get('display-board-themes').textContent), false);
  assert.equal(/classic/i.test(byId.get('display-tile-themes').textContent), false);
  assert.equal(byId.get('display-board-themes').children.length, 6);
  assert.equal(byId.get('display-tile-themes').children.length, 5);
  const centerCell = byId.get('board-grid').children[7 * 15 + 7];
  assert.equal(centerCell.classList.contains('is-start'), true);
  assert.equal(centerCell.textContent.includes('★'), false);
  assert.equal(centerCell.textContent.includes('✦'), false);
  assert.equal(centerCell.textContent, '2W');
  assert.equal(byId.get('commentary-body').textContent.includes('★'), false);

  // 3b. Back-to-Home shows In-Progress Resume card, and tapping Resume returns to Match Screen
  byId.get('btn-back-home').click();
  assert.equal(byId.get('screen-home').classList.contains('hidden'), false);
  assert.equal(byId.get('home-resume-section').classList.contains('hidden'), false);
  byId.get('btn-home-resume').click();
  assert.equal(byId.get('screen-match').classList.contains('hidden'), false);

  // 4. Theme toggle flips dark -> light and persists in localStorage with Android Light M3 primary
  const darkBg = document.documentElement.style.getPropertyValue('--bg');
  byId.get('btn-theme').click();
  assert.equal(document.documentElement.dataset.theme, 'light');
  assert.equal(localStorage.getItem('cw-theme'), 'light');
  assert.notEqual(document.documentElement.style.getPropertyValue('--bg'), darkBg);
  assert.equal(document.documentElement.style.getPropertyValue('--primary'), '#00527a');

  // 4b. Display & Accessibility modal updates Board Theme, Tile Theme, High Contrast, Color Vision, Font & Coordinates
  byId.get('btn-display').click();
  assert.equal(byId.get('modal-display').classList.contains('hidden'), false);

  // Switch Board Theme to Tournament Emerald (index 1)
  byId.get('display-board-themes').children[1].click();
  assert.equal(document.documentElement.style.getPropertyValue('--bg-cell'), '#d5e9dc');

  // Switch Tile Theme to Slate Dark (index 3)
  byId.get('display-tile-themes').children[3].click();
  assert.equal(document.documentElement.style.getPropertyValue('--tile-face'), '#1f2736');
  assert.equal(document.documentElement.style.getPropertyValue('--tile-ink'), '#f7f9fc');

  // Toggle High Contrast AAA + Deuteranopia/Protanopia palette + Reading Font + Coordinates + Bonus Patterns
  byId.get('display-high-contrast').checked = true;
  byId.get('display-high-contrast').dispatchEvent({ type: 'change', target: byId.get('display-high-contrast') });
  assert.equal(document.documentElement.style.getPropertyValue('--primary'), '#003355');

  byId.get('display-color-vision').value = 'DEUTERANOPIA_PROTANOPIA';
  byId.get('display-color-vision').dispatchEvent({ type: 'change', target: byId.get('display-color-vision') });
  assert.equal(document.documentElement.style.getPropertyValue('--bonus-tw'), '#6b3100');

  byId.get('display-reading-font').value = 'HYPERLEGIBLE';
  byId.get('display-reading-font').dispatchEvent({ type: 'change', target: byId.get('display-reading-font') });
  assert.match(document.documentElement.style.getPropertyValue('--font-body'), /Atkinson Hyperlegible/);

  byId.get('display-show-coords').checked = true;
  byId.get('display-show-coords').dispatchEvent({ type: 'change', target: byId.get('display-show-coords') });
  assert.equal(byId.get('board-col-headers').classList.contains('hidden'), false);
  assert.equal(byId.get('board-col-headers').children.length, 15);
  assert.equal(byId.get('board-row-headers').children.length, 15);

  byId.get('display-bonus-patterns').checked = true;
  byId.get('display-bonus-patterns').dispatchEvent({ type: 'change', target: byId.get('display-bonus-patterns') });
  assert.equal(document.documentElement.dataset.bonusPatterns, 'true');

  // Reset Defaults restores standard palette & hides coordinates
  byId.get('btn-display-reset').click();
  assert.equal(document.documentElement.style.getPropertyValue('--bonus-tw'), '#9a2b00');
  assert.equal(byId.get('board-col-headers').classList.contains('hidden'), true);

  // 5. Dictionary lookup form validates valid & invalid words via real Wasm lexicon
  byId.get('lookup-input').value = 'quartz';
  byId.get('lookup-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  assert.equal(byId.get('lookup-result').classList.contains('valid'), true);
  assert.match(byId.get('lookup-result').textContent, /QUARTZ.*valid word/i);

  byId.get('lookup-input').value = 'zzzqqqxxx';
  byId.get('lookup-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  assert.equal(byId.get('lookup-result').classList.contains('invalid'), true);

  // 6. Hint button finds a legal move and populates draft preview score & Android-style Play Word (+XX) label
  byId.get('btn-hint').click();
  await new Promise((r) => setTimeout(r, 40));
  assert.equal(byId.get('btn-play').disabled, false, 'Hint should enable Play button with valid draft');
  assert.match(byId.get('btn-play').textContent, /Play Word \(\+\d+\)/);
  assert.equal(byId.get('preview-score').classList.contains('hidden'), false);
});

test('app.js auto-opens Multiplayer modal and prefills room code & relay URL from invite query params', async () => {
  const { sandbox, byId } = buildDomFromIndexHtml('?room=k7m9pq&relay=wss%3A%2F%2Fcustom.relay.example%2Fws');
  vm.runInNewContext(appJsSource, sandbox, { filename: 'app.js' });

  for (let i = 0; i < 60; i++) {
    if (!byId.get('modal-multiplayer').classList.contains('hidden')) break;
    await new Promise((r) => setTimeout(r, 25));
  }

  assert.equal(byId.get('modal-multiplayer').classList.contains('hidden'), false);
  assert.equal(byId.get('mp-join-code').value, 'K7M9PQ');
  assert.equal(byId.get('mp-relay-url').value, 'wss://custom.relay.example/ws');
});

test('app.js launches Growing Board Chase from Android-matched Home Mode Launcher card with HUD badge and center danger-ring highlight', async () => {
  const { sandbox, byId, document, fetchedUrls } = buildDomFromIndexHtml('');
  vm.runInNewContext(appJsSource, sandbox, { filename: 'app.js' });

  for (let i = 0; i < 60; i++) {
    if (fetchedUrls.includes('lexicons/bundled/en-open.lex')) break;
    await new Promise((r) => setTimeout(r, 25));
  }

  // Click Growing Board launcher card directly on the Home screen -> opens Setup pre-selected to Growing Board
  const gbLauncher = document.querySelector('[data-launch-mode="GROWING_SOLO"]');
  assert.ok(gbLauncher, 'Expected Growing Board launcher card on Home screen');
  gbLauncher.click();

  assert.equal(byId.get('modal-new-match').classList.contains('hidden'), false);
  assert.equal(byId.get('cfg-growing-decay-field').classList.contains('hidden'), false);
  assert.equal(byId.get('cfg-growing-decay-style-field').classList.contains('hidden'), true);

  // Enable Hard Mode -> decay style selector appears; pick CHASE and start!
  byId.get('cfg-hard-decay').checked = true;
  byId.get('cfg-hard-decay').dispatchEvent({ type: 'change', target: byId.get('cfg-hard-decay') });
  assert.equal(byId.get('cfg-growing-decay-style-field').classList.contains('hidden'), false);
  byId.get('cfg-decay-style').value = 'CHASE';

  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  for (let i = 0; i < 40; i++) {
    if (byId.get('board-grid').children.length === 25) break;
    await new Promise((r) => setTimeout(r, 25));
  }

  assert.equal(byId.get('screen-match').classList.contains('hidden'), false);
  assert.equal(byId.get('board-grid').children.length, 25);
  assert.match(byId.get('mode-hud').textContent, /Chase · Decay:/);
  const centerCell = byId.get('board-grid').children[2 * 5 + 2];
  assert.equal(centerCell.classList.contains('decay-danger'), true);
});
