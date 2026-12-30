import assert from 'node:assert/strict';
import fs from 'node:fs';
import { createRequire } from 'node:module';
import test from 'node:test';
import vm from 'node:vm';

import './build/compileSync/wasmJs/main/productionExecutable/kotlin/competitive-words-wasm.mjs';

const require = createRequire(import.meta.url);
const { CwMultiplayerManager } = require('./src/wasmJsMain/resources/multiplayer.js');
const indexHtml = fs.readFileSync('web/src/wasmJsMain/resources/index.html', 'utf8');
const stylesCss = fs.readFileSync('web/src/wasmJsMain/resources/styles.css', 'utf8');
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
  get childNodes() { return this.children; }
  get parentElement() { return this.parentNode; }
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
  focus() {
    if (this._ownerDocument) this._ownerDocument.activeElement = this;
  }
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
  getContext(type) {
    if (this.tagName !== 'CANVAS' || type !== '2d') return null;
    if (!this._ctx2d) {
      this._ctx2d = {
        fillStyle: '',
        strokeStyle: '',
        lineWidth: 1,
        clearRect() {},
        fillRect() {},
        strokeRect() {}
      };
    }
    return this._ctx2d;
  }
}

function matchesSimpleSelector(node, sel) {
  if (sel.includes(',')) {
    return sel.split(',').some((part) => matchesSimpleSelector(node, part));
  }
  const trimmed = sel.trim();
  if (trimmed.includes(' ')) {
    const parts = trimmed.split(/\s+/);
    const leaf = parts[parts.length - 1];
    return matchesSimpleSelector(node, leaf);
  }
  if (trimmed.includes(':not(')) {
    const negations = [];
    const base = trimmed.replace(/:not\(([^)]+)\)/g, (_, inner) => {
      negations.push(inner.trim());
      return '';
    }).trim();
    if (base && !matchesSimpleSelector(node, base)) return false;
    return negations.every((neg) => !matchesSimpleSelector(node, neg));
  }
  if (trimmed.startsWith('[') && trimmed.endsWith(']')) {
    const inner = trimmed.slice(1, -1);
    const eqIdx = inner.indexOf('=');
    const getAttr = (k) => {
      if (k === 'disabled' && node.disabled) return '';
      if (Object.prototype.hasOwnProperty.call(node.attributes, k)) return node.attributes[k];
      if (k.startsWith('data-')) {
        const camel = k.slice(5).replace(/-([a-z])/g, (_, c) => c.toUpperCase());
        if (Object.prototype.hasOwnProperty.call(node.dataset, camel)) return node.dataset[camel];
      }
      return undefined;
    };
    if (eqIdx === -1) return getAttr(inner) !== undefined;
    const key = inner.slice(0, eqIdx).trim();
    const val = inner.slice(eqIdx + 1).trim().replace(/^["']|["']$/g, '');
    return getAttr(key) === val;
  }
  if (trimmed.startsWith('.')) return node.classList.contains(trimmed.slice(1));
  if (trimmed.startsWith('#')) return node.id === trimmed.slice(1);
  return node.tagName.toLowerCase() === trimmed.toLowerCase();
}

let closePreviousPage = () => {};

/**
 * Timers for a newly opened page. Every page in this file plays on the one shared engine, so opening a page stops
 * the timers of the page before it, as closing that tab would. Otherwise an earlier test's game clock can take the
 * computer's turn in a later test, which then waits for that turn forever.
 */
function openPageTimers() {
  closePreviousPage();
  let open = true;
  closePreviousPage = () => { open = false; };
  const whileOpen = (fn) => (...args) => { if (open) fn(...args); };
  return {
    setTimeout: (fn, ms, ...args) => setTimeout(whileOpen(fn), ms, ...args),
    clearTimeout,
    setInterval: (fn, ms, ...args) => {
      const handle = setInterval(() => (open ? fn(...args) : clearInterval(handle)), ms);
      return handle;
    },
    clearInterval
  };
}

/** Deals a rack that has a word. Quick Play deals at random, and about 1 rack in 100 has none, so no hint either. */
function dealPlayableRack(win) {
  const engine = win.cwWasm;
  win.cwWasm = {
    ...engine,
    startMode: (config) => engine.startMode(JSON.stringify({ ...JSON.parse(config), seed: 2026 }))
  };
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
      attrs['data-brush'] ||
      attrs['data-board-template'] ||
      attrs['data-shifty-interval'] ||
      attrs['data-ring-center'] ||
      attrs['data-cfg-shifty-interval'] ||
      attrs['data-cfg-ring-center'] ||
      attrs['data-display-scale'] ||
      attrs['data-display-preset'] ||
      attrs['data-clock-mode'] ||
      attrs['data-overtime-policy'] ||
      attrs['data-challenge-policy'] ||
      attrs['data-ratio-preset'] ||
      attrs['data-ratio-nudge'] ||
      attrs['data-close'] ||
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
  if (byId.has('cfg-theme-rack')) byId.get('cfg-theme-rack').value = '10';
  if (byId.has('cfg-ai-level')) byId.get('cfg-ai-level').value = '5';
  if (byId.has('cfg-coop-target')) byId.get('cfg-coop-target').value = '350';
  if (byId.has('cfg-shifty-size')) byId.get('cfg-shifty-size').value = '11';
  if (byId.has('cfg-shifty-lines')) byId.get('cfg-shifty-lines').checked = true;
  if (byId.has('re-bonus-kind')) byId.get('re-bonus-kind').value = 'SCALED_STANDARD';
  if (byId.has('re-geo-pattern')) byId.get('re-geo-pattern').value = 'RINGS';
  if (byId.has('re-symmetry')) byId.get('re-symmetry').value = 'FOUR_WAY';

  const storage = new Map();
  const localStorage = {
    getItem: (k) => (storage.has(k) ? storage.get(k) : null),
    setItem: (k, v) => storage.set(k, String(v)),
    removeItem: (k) => storage.delete(k)
  };

  const docListeners = new Map();
  const document = {
    documentElement: docElement,
    body,
    activeElement: body,
    getElementById: (id) => byId.get(id) || null,
    createElement: (tag) => {
      const node = new FakeElement(tag);
      node._ownerDocument = document;
      return node;
    },
    createDocumentFragment: () => new FakeElement('fragment'),
    querySelectorAll: (sel) => allElements.filter((e) => matchesSimpleSelector(e, sel)),
    querySelector: (sel) => allElements.find((e) => matchesSimpleSelector(e, sel)) || null,
    addEventListener: (type, fn) => {
      if (!docListeners.has(type)) docListeners.set(type, []);
      docListeners.get(type).push(fn);
    },
    dispatchEvent: (ev) => {
      for (const fn of docListeners.get(ev.type) || []) fn(ev);
    }
  };
  for (const node of allElements) node._ownerDocument = document;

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
    ...openPageTimers()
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
  dealPlayableRack(sandbox.window);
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
  assert.equal(byId.has('home-preset-strip'), false);
  assert.ok(byId.get('home-rulesets-list').children.length >= 3);

  // Switch Home tab to Compete, Progress, Tools, and back to Play
  document.querySelector('[data-home-tab="daily"]').click();
  assert.equal(byId.get('home-tab-daily').classList.contains('hidden'), false);
  assert.equal(byId.get('home-tab-play').classList.contains('hidden'), true);
  document.querySelector('[data-home-tab="you"]').click();
  assert.equal(byId.get('home-tab-you').classList.contains('hidden'), false);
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

  // 4. Display & Accessibility modal toggles Light theme (single path — no duplicate btn-theme) & persists in localStorage with Android Light M3 primary
  const darkBg = document.documentElement.style.getPropertyValue('--bg');
  byId.get('btn-display').click();
  assert.equal(byId.get('modal-display').classList.contains('hidden'), false);
  byId.get('display-theme-light').click();
  assert.equal(document.documentElement.dataset.theme, 'light');
  assert.equal(localStorage.getItem('cw-theme'), 'light');
  assert.notEqual(document.documentElement.style.getPropertyValue('--bg'), darkBg);
  assert.equal(document.documentElement.style.getPropertyValue('--primary'), '#00527a');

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
  assert.match(byId.get('mode-hud').textContent, /Chase · (?:⏱|⏸) \d+s/);
  const centerCell = byId.get('board-grid').children[2 * 5 + 2];
  assert.equal(centerCell.classList.contains('decay-danger'), true);
});

async function bootApp(searchQuery = '', initialStorage = null, prepareWindow = null) {
  const ctx = buildDomFromIndexHtml(searchQuery);
  prepareWindow?.(ctx.sandbox.window);
  if (initialStorage) {
    for (const [k, v] of Object.entries(initialStorage)) {
      ctx.localStorage.setItem(k, v);
    }
  }
  vm.runInNewContext(appJsSource, ctx.sandbox, { filename: 'app.js' });
  for (let i = 0; i < 60; i++) {
    if (ctx.fetchedUrls.includes('lexicons/bundled/en-open.lex')) break;
    await new Promise((r) => setTimeout(r, 25));
  }
  return ctx;
}

async function waitForCondition(predicate, tries = 50) {
  for (let i = 0; i < tries; i++) {
    if (predicate()) return true;
    await new Promise((r) => setTimeout(r, 25));
  }
  return predicate();
}

test('Compete tab launches all 9 Daily & Solo Challenges and wires AI Ladder progression', async () => {
  const preSeeded = JSON.stringify({
    games: 2,
    wins: 2,
    totalScore: 600,
    bestWord: 'QUARTZ',
    bestWordScore: 68,
    beatenLadderLevels: [1, 2],
    recentGames: []
  });
  const { byId, document } = await bootApp('', { 'cw-browser-stats': preSeeded });

  // Switch to Compete tab
  document.querySelector('[data-home-tab="daily"]').click();
  assert.equal(byId.get('home-tab-daily').classList.contains('hidden'), false);
  assert.match(byId.get('home-ladder-progress-label').textContent, /2 \/ 12/);

  // Launch each of the 9 Daily & Solo Challenge quick-launch buttons
  const quickModes = [
    { id: 'DAILY_MATCH', expectBoard: true },
    { id: 'DAILY_PUZZLE', expectBoard: true },
    { id: 'GRIDLOCK_MEDIUM', expectBoard: true },
    { id: 'DAILY_BRIDGE', expectBoard: true },
    { id: 'DAILY_BOARD_CLEAR', expectBoard: true },
    { id: 'CLEAR_THE_BAG', expectBoard: true },
    { id: 'SPEED_BLITZ', expectBoard: true },
    { id: 'SOLITAIRE', expectBoard: true },
    { id: 'DUPLICATE', expectBoard: true }
  ];

  for (const mode of quickModes) {
    const btn = document.querySelector(`[data-quick-launch="${mode.id}"]`);
    assert.ok(btn, `Expected quick-launch button for ${mode.id}`);
    btn.click();
    const loaded = await waitForCondition(() =>
      !byId.get('screen-match').classList.contains('hidden') &&
      byId.get('board-grid').children.length > 0
    );
    assert.equal(loaded, true, `${mode.id} should launch into Match screen with rendered board`);
    if (mode.id === 'SPEED_BLITZ') {
      assert.match(byId.get('btn-swap').textContent, /Dump/i);
    }
    if (mode.id === 'SOLITAIRE') {
      assert.equal(byId.get('scoreboard').children.length, 1, 'Solitaire should have 1 seat');
    }
    if (mode.id === 'DAILY_PUZZLE') {
      assert.equal(byId.get('btn-mode-extra').classList.contains('hidden'), false);
      byId.get('btn-mode-extra').click();
      await new Promise((r) => setTimeout(r, 30));
    }
    byId.get('btn-back-home').click();
    assert.equal(byId.get('screen-home').classList.contains('hidden'), false);
  }

  // AI Ladder: Challenge Next should pick Level 3 (since levels 1 & 2 are pre-seeded as beaten)
  byId.get('btn-ladder-challenge-next').click();
  await waitForCondition(() => !byId.get('screen-match').classList.contains('hidden'));
  assert.equal(byId.get('cfg-ai-level').value, '3');

  // Return home and click Level 10 tile directly in the 12-level AI Ladder grid
  byId.get('btn-back-home').click();
  const level10Tile = byId.get('home-ladder-grid').children[9];
  assert.ok(level10Tile, 'Expected Level 10 ladder tile');
  level10Tile.click();
  await waitForCondition(() => !byId.get('screen-match').classList.contains('hidden'));
  assert.equal(byId.get('cfg-ai-level').value, '10');

  // Ladder has a single Challenge CTA without a duplicate Match Setup button
  byId.get('btn-back-home').click();
  assert.equal(byId.has('btn-ladder-custom'), false, 'AI Ladder must not duplicate Match Setup button');
});

test('Play tab wires Ruleset cards, Featured Presets, Language switch, and Special & Item Mode launchers', async () => {
  const { byId, document, fetchedUrls } = await bootApp('');

  // 1. Select a non-default ruleset card in Home Game Rules list -> summary updates
  const rulesetCards = byId.get('home-rulesets-list').children;
  assert.ok(rulesetCards.length >= 3, 'Expected multiple selectable rulesets');
  const secondRulesetText = rulesetCards[1].textContent;
  rulesetCards[1].click();
  assert.ok(byId.get('quick-play-summary').textContent.length > 0);
  assert.ok(secondRulesetText.length > 0);

  // 2. Switch Active Language to Spanish via Tools -> Dictionaries modal -> syncs setup & multiplayer selects and loads es-starter.lex
  document.querySelector('[data-home-tab="you"]').click();
  byId.get('btn-tools-dictionaries').click();
  assert.equal(byId.get('modal-dictionaries').classList.contains('hidden'), false);
  byId.get('home-language-select').value = 'es';
  byId.get('home-language-select').dispatchEvent({ type: 'change', target: byId.get('home-language-select') });
  assert.equal(byId.get('cfg-language').value, 'es');
  assert.equal(byId.get('mp-host-language').value, 'es');
  byId.get('modal-dictionaries').classList.add('hidden');
  document.querySelector('[data-home-tab="play"]').click();

  // Select a ruleset card in the unified Game Rules list and launch Quick Play -> fetches Spanish lexicon and starts match
  const firstRulesetMain = byId.get('home-rulesets-list').children[0].querySelector('.ruleset-card-main');
  assert.ok(firstRulesetMain, 'Expected ruleset card button');
  firstRulesetMain.click();
  byId.get('btn-quick-play').click();
  const esLoaded = await waitForCondition(() =>
    fetchedUrls.includes('lexicons/bundled/es-starter.lex') &&
    !byId.get('screen-match').classList.contains('hidden')
  );
  assert.equal(esLoaded, true, 'Switching Home language to es should load es-starter.lex on launch');

  // Switch back to English for mode launcher tests
  byId.get('btn-back-home').click();
  byId.get('home-language-select').value = 'en';
  byId.get('home-language-select').dispatchEvent({ type: 'change', target: byId.get('home-language-select') });

  // 3. Verify single Multiplayer & Bots card, + New Rules, and Quick Play customize (no duplicate Custom Rules tile)
  byId.get('btn-home-play-friends').click();
  assert.equal(byId.get('modal-multiplayer').classList.contains('hidden'), false);
  byId.get('modal-multiplayer').classList.add('hidden');

  assert.equal(byId.has('btn-home-custom-setup'), false, 'Play tab must not duplicate Custom Rules tile alongside Game Rules');
  assert.equal(byId.has('home-preset-strip'), false, 'Play tab must not duplicate Featured Game Presets strip alongside Game Rules');

  byId.get('btn-quick-customize').click();
  assert.equal(byId.get('modal-new-match').classList.contains('hidden'), false);
  byId.get('modal-new-match').classList.add('hidden');

  // 4. In-Development Modes start collapsed behind an expanding toggle on Home and Multiplayer modal
  assert.equal(byId.get('home-in-dev-modes-panel').classList.contains('hidden'), true, 'In-Development Modes panel must start collapsed on Home');
  assert.equal(byId.get('btn-home-in-dev-toggle').getAttribute('aria-expanded'), 'false');
  byId.get('btn-home-in-dev-toggle').click();
  assert.equal(byId.get('home-in-dev-modes-panel').classList.contains('hidden'), false, 'Clicking toggle expands In-Development Modes panel');
  assert.equal(byId.get('btn-home-in-dev-toggle').getAttribute('aria-expanded'), 'true');
  byId.get('btn-home-in-dev-toggle').click();
  assert.equal(byId.get('home-in-dev-modes-panel').classList.contains('hidden'), true, 'Clicking toggle again collapses In-Development Modes panel');
  assert.equal(byId.get('btn-home-in-dev-toggle').getAttribute('aria-expanded'), 'false');
  byId.get('btn-home-in-dev-toggle').click();

  // Multiplayer mode selector hides In-Development modes until its toggle is expanded
  const initialMpHostModes = byId.get('mp-host-mode').children.map((o) => o.value);
  assert.equal(initialMpHostModes.includes('TERRITORY'), false, 'Multiplayer mode selector must hide In-Development modes by default');
  assert.equal(byId.get('btn-mp-host-in-dev-toggle').getAttribute('aria-expanded'), 'false');
  byId.get('btn-mp-host-in-dev-toggle').click();
  assert.equal(byId.get('btn-mp-host-in-dev-toggle').getAttribute('aria-expanded'), 'true');
  const expandedMpHostModes = byId.get('mp-host-mode').children.map((o) => o.value);
  assert.equal(expandedMpHostModes.includes('TERRITORY'), true, 'Expanding Multiplayer toggle reveals In-Development modes');
  byId.get('btn-mp-host-in-dev-toggle').click();
  assert.equal(byId.get('mp-host-mode').children.map((o) => o.value).includes('TERRITORY'), false, 'Collapsing Multiplayer toggle hides In-Development modes again');

  // All 6 In-Development Mode + Featured Mode launcher cards open Setup with their mode selected in #mode-cards-grid
  const launchModes = [
    { attr: 'FREE_FOR_ALL', titleMatch: /Free-for-All/i, inDev: false },
    { attr: 'THEME_MODE', titleMatch: /Theme/i, inDev: true },
    { attr: 'TERRITORY', titleMatch: /Territory/i, inDev: true },
    { attr: 'DRAFT', titleMatch: /Draft/i, inDev: true },
    { attr: 'BOMB_SQUARES', titleMatch: /Bomb/i, inDev: true },
    { attr: 'COOP_CROSSWORD', titleMatch: /Co-op/i, inDev: true },
    { attr: 'KING_OF_THE_HILL', titleMatch: /King of the Hill/i, inDev: true },
    { attr: 'ITEM_MODE', titleMatch: /Item/i, inDev: false }
  ];
  for (const { attr, titleMatch, inDev } of launchModes) {
    const card = document.querySelector(`[data-launch-mode="${attr}"]`);
    assert.ok(card, `Expected launcher card for ${attr}`);
    card.click();
    assert.equal(byId.get('modal-new-match').classList.contains('hidden'), false, `${attr} launcher should open Setup`);
    assert.equal(
      byId.get('setup-in-dev-badge').classList.contains('hidden'),
      !inDev,
      `${attr} should ${inDev ? 'show' : 'hide'} the In Development badge in Setup`
    );
    const selectedCard = byId.get('mode-cards-grid').children.find((c) => c.classList.contains('selected'));
    assert.ok(selectedCard, `${attr} launcher should highlight a selected mode card`);
    assert.match(selectedCard.textContent, titleMatch, `${attr} selected mode card should match title`);
    byId.get('modal-new-match').classList.add('hidden');
  }
  const shiftyCard = document.querySelector('[data-launch-mode="SHIFTY"]');
  assert.ok(shiftyCard, 'Expected standalone Shifty Mode launcher card');
  shiftyCard.click();
  assert.equal(byId.get('modal-new-match').classList.contains('hidden'), false);
  assert.equal(byId.get('cfg-preset-field').classList.contains('hidden'), true, 'Standalone Shifty Mode hides Standard preset picker');
  assert.equal(byId.get('cfg-shifty-section').classList.contains('hidden'), false, 'Standalone Shifty Mode shows Shifty settings');
  byId.get('modal-new-match').classList.add('hidden');

  // 5. Submit Item Mode from Setup -> renders starter Item Tray and activates starter item on click
  document.querySelector('[data-launch-mode="ITEM_MODE"]').click();
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  const itemReady = await waitForCondition(() =>
    !byId.get('screen-match').classList.contains('hidden') &&
    !byId.get('item-tray').classList.contains('hidden') &&
    byId.get('item-tray').querySelectorAll('.item-card-btn').length > 0
  );
  assert.equal(itemReady, true, 'Item Mode should reveal populated Item Tray');
  const firstItemBtn = byId.get('item-tray').querySelector('.item-card-btn');
  assert.ok(firstItemBtn, 'Expected starter tactical item card button');
  firstItemBtn.click();
  assert.equal(byId.get('item-tray').classList.contains('hidden'), false);
});

test('Match screen full turn lifecycle (Play, Recall, Swap, Pass, Overflow Menu, Bag/History tabs, Resign) updates Progress stats', async () => {
  const { byId, document, localStorage } = await bootApp('', null, dealPlayableRack);

  // Before finishing any game, Progress tab shows 0 matches & Quick-Start Tips
  document.querySelector('[data-home-tab="you"]').click();
  assert.equal(byId.get('stat-games').textContent, '0');
  assert.equal(byId.get('home-quick-tips-card').classList.contains('hidden'), false);
  assert.equal(byId.get('home-recent-games-list').children.length, 0);

  // Start Quick Play
  document.querySelector('[data-home-tab="play"]').click();
  byId.get('btn-quick-play').click();
  await waitForCondition(() =>
    !byId.get('screen-match').classList.contains('hidden') &&
    byId.get('board-grid').children.length === 225 &&
    byId.get('rack-row').children.length === 7
  );

  // Overflow menu toggles open/closed and opens How to Play modal
  assert.equal(byId.get('match-overflow-menu').classList.contains('hidden'), true);
  byId.get('btn-match-menu').click();
  assert.equal(byId.get('match-overflow-menu').classList.contains('hidden'), false);
  assert.equal(byId.get('btn-match-menu').getAttribute('aria-expanded'), 'true');
  byId.get('btn-how-to-play').click();
  assert.equal(byId.get('modal-how-to-play').classList.contains('hidden'), false);
  assert.equal(byId.get('match-overflow-menu').classList.contains('hidden'), true);
  byId.get('modal-how-to-play').classList.add('hidden');

  // Hint -> Recall clears draft & disables Play
  byId.get('btn-hint').click();
  await new Promise((r) => setTimeout(r, 40));
  assert.equal(byId.get('btn-play').disabled, false);
  byId.get('btn-recall').click();
  assert.equal(byId.get('btn-play').disabled, true);
  assert.equal(byId.get('preview-score').classList.contains('hidden'), true);

  // Sort rack cycles without error
  byId.get('btn-sort').click();
  assert.equal(byId.get('rack-row').children.length, 7);

  // Hint -> Play Word commits a real move through Wasm engine & updates History + Unified Bag modal
  byId.get('btn-hint').click();
  await new Promise((r) => setTimeout(r, 40));
  assert.equal(byId.get('btn-play').disabled, false);
  byId.get('btn-play').click();
  const turnCommitted = await waitForCondition(() => byId.get('history-list').children.length >= 1, 60);
  assert.equal(turnCommitted, true, 'Committing Hint play should record move in turn history');

  // Open unified Bag & Turn History modal via single TopAppBar Bag icon button and switch tabs
  assert.equal(byId.has('btn-match-title-bag'), false, 'Match TopAppBar title must not duplicate the Bag/History icon button');
  byId.get('btn-bag').click();
  assert.equal(byId.get('modal-bag').classList.contains('hidden'), false);
  assert.equal(byId.get('bag-pane-tiles').classList.contains('hidden'), false);
  assert.equal(byId.get('bag-pane-history').classList.contains('hidden'), true);
  byId.get('bag-tab-history').click();
  assert.equal(byId.get('bag-pane-history').classList.contains('hidden'), false);
  assert.equal(byId.get('bag-pane-tiles').classList.contains('hidden'), true);
  assert.ok(byId.get('modal-history-list').children.length >= 1, 'Unified modal Turn Log should sync with history');
  byId.get('bag-tab-tiles').click();
  assert.equal(byId.get('bag-pane-tiles').classList.contains('hidden'), false);
  byId.get('modal-bag').classList.add('hidden');

  // Wait for AI turn to finish so human can act again
  await waitForCondition(() => !byId.get('btn-pass').disabled, 80);

  // Enter Swap mode, select first rack tile, then cancel -> hides swap banner
  byId.get('btn-swap').click();
  assert.equal(byId.get('swap-banner').classList.contains('hidden'), false);
  byId.get('rack-row').children[0].click();
  assert.equal(byId.get('btn-swap-confirm').disabled, false);
  byId.get('btn-swap-cancel').click();
  assert.equal(byId.get('swap-banner').classList.contains('hidden'), true);

  // Enter Swap mode again and confirm tile swap
  byId.get('btn-swap').click();
  byId.get('rack-row').children[0].click();
  byId.get('btn-swap-confirm').click();
  await waitForCondition(() => byId.get('swap-banner').classList.contains('hidden'), 60);
  await waitForCondition(() => !byId.get('btn-pass').disabled, 80);

  // Pass turn
  const historyBeforePass = byId.get('history-list').children.length;
  byId.get('btn-pass').click();
  await waitForCondition(() => byId.get('history-list').children.length > historyBeforePass, 80);
  await waitForCondition(() => !byId.get('btn-resign').disabled, 80);

  // Resign match -> persists browser stats and populates Home Progress tab
  byId.get('btn-resign').click();
  await waitForCondition(() => Boolean(localStorage.getItem('cw-browser-stats')), 40);
  const savedStats = JSON.parse(localStorage.getItem('cw-browser-stats'));
  assert.equal(savedStats.games, 1);
  assert.equal(savedStats.recentGames.length, 1);

  byId.get('btn-back-home').click();
  document.querySelector('[data-home-tab="you"]').click();
  assert.equal(byId.get('stat-games').textContent, '1');
  assert.equal(byId.get('home-quick-tips-card').classList.contains('hidden'), true);
  assert.equal(byId.get('home-recent-games-list').children.length, 1);
});

test('Tools tab wires 4 unique Android-matched tiles, TopAppBar owns Display, and duplicate menu paths are eliminated', async () => {
  const { sandbox, byId, document } = await bootApp('');

  // Verify duplicate navigation entry points are removed across Home & Match
  for (const removedId of [
    'btn-home-theme',
    'btn-home-custom-setup',
    'home-preset-strip',
    'btn-ladder-custom',
    'btn-tools-display',
    'btn-tools-multiplayer',
    'btn-match-title-bag',
    'btn-new-match',
    'btn-multiplayer',
    'btn-lookup',
    'btn-theme'
  ]) {
    assert.equal(byId.has(removedId), false, `Duplicate navigation element #${removedId} must not exist`);
  }

  // Home TopAppBar Aa button is the single Home entry for Display & Accessibility
  byId.get('btn-home-display').click();
  assert.equal(byId.get('modal-display').classList.contains('hidden'), false);
  sandbox.dispatchEvent({ type: 'keydown', key: 'Escape', target: document.body, preventDefault() {} });
  assert.equal(byId.get('modal-display').classList.contains('hidden'), true);

  // Open Tools tab
  document.querySelector('[data-home-tab="you"]').click();
  assert.equal(byId.get('home-tab-you').classList.contains('hidden'), false);

  // 1. Word Lookup tile
  byId.get('btn-tools-lookup').click();
  await waitForCondition(() => !byId.get('modal-lookup').classList.contains('hidden'));
  assert.equal(byId.get('modal-lookup').classList.contains('hidden'), false);

  // Pressing Escape closes open modals
  sandbox.dispatchEvent({ type: 'keydown', key: 'Escape', target: document.body, preventDefault() {} });
  assert.equal(byId.get('modal-lookup').classList.contains('hidden'), true);

  // 2. How to Play tile
  byId.get('btn-tools-guide').click();
  assert.equal(byId.get('modal-how-to-play').classList.contains('hidden'), false);
  sandbox.dispatchEvent({ type: 'keydown', key: 'Escape', target: document.body, preventDefault() {} });
  assert.equal(byId.get('modal-how-to-play').classList.contains('hidden'), true);

  // 3. Dictionaries tile opens dedicated Dictionaries & Languages modal (not Match Setup)
  byId.get('btn-tools-dictionaries').click();
  assert.equal(byId.get('modal-dictionaries').classList.contains('hidden'), false);
  assert.equal(byId.get('modal-new-match').classList.contains('hidden'), true);
  sandbox.dispatchEvent({ type: 'keydown', key: 'Escape', target: document.body, preventDefault() {} });
  assert.equal(byId.get('modal-dictionaries').classList.contains('hidden'), true);

  // 4. Practice Tools tile launches live Rack Trainer in Match screen
  byId.get('btn-tools-practice').click();
  const practiceReady = await waitForCondition(() =>
    !byId.get('screen-match').classList.contains('hidden') &&
    !byId.get('practice-stage').classList.contains('hidden')
  );
  assert.equal(practiceReady, true, 'Practice Tools should launch live Rack Practice screen');

  // Keyboard shortcut guard: Start a Standard match, return Home, press 'h' -> must NOT trigger Hint while on Home
  byId.get('btn-back-home').click();
  document.querySelector('[data-home-tab="play"]').click();
  byId.get('btn-quick-play').click();
  await waitForCondition(() => byId.get('board-grid').children.length === 225);
  byId.get('btn-back-home').click();
  sandbox.dispatchEvent({ type: 'keydown', key: 'h', target: document.body, preventDefault() {} });
  await new Promise((r) => setTimeout(r, 30));
  assert.equal(byId.get('btn-play').disabled, true, 'Keyboard shortcut H must be ignored while on Home screen');
});

test('WASM HTML & CSS maintain legal zero-star compliance, no Classic labels, and Android responsive layouts', () => {
  // Zero center star glyphs anywhere in index.html or styles.css
  assert.equal(indexHtml.includes('★'), false, 'index.html must never contain a center star glyph');
  assert.equal(indexHtml.includes('✦'), false, 'index.html must never contain a four-point star glyph');
  assert.equal(stylesCss.includes('★'), false, 'styles.css must never contain a center star glyph');
  assert.equal(stylesCss.includes('✦'), false, 'styles.css must never contain a four-point star glyph');

  // Zero visible "Classic" wording and consistent Android "In-Development Modes" terminology in index.html
  const strippedHtml = indexHtml.replace(/<!--[\s\S]*?-->/g, '');
  assert.equal(/\bclassic\b/i.test(strippedHtml), false, 'index.html must not contain Classic wording');
  assert.equal(/\bspecial modes\b/i.test(strippedHtml), false, 'index.html must use Android In-Development Modes label, not Special Modes');
  assert.match(strippedHtml, /In-Development Modes/);
  assert.match(strippedHtml, /In Development/);

  // Android-matched adaptive NavigationRail / BottomBar (840px) & two-pane / portrait Match layout (960px)
  assert.match(stylesCss, /@media\s*\(max-width:\s*840px\)/);
  assert.match(stylesCss, /@media\s*\(max-width:\s*960px\)/);
  assert.match(stylesCss, /1\.35fr/);
  assert.match(stylesCss, /display:\s*contents/);

  // #23: Accessible labels associated with AI difficulty range input and custom dictionary file input
  assert.match(indexHtml, /<label\s+for="cfg-ai-level"[^>]*>AI Difficulty<\/label>/);
  assert.match(indexHtml, /<label\s+for="cfg-custom-dict"[^>]*>Optional Custom Word List/);
});

test('PR #3 UI regressions: Cancel button, staged custom dict, keyboard aiming, cursor advance, resigned winner, and 3P resign handoff', async () => {
  const { sandbox, byId, document, localStorage } = await bootApp('', null, dealPlayableRack);

  // #21 & #22: Open New Match setup, stage a custom dictionary file, then click Cancel -> must close modal & NOT load dictionary
  byId.get('btn-quick-customize').click();
  assert.equal(byId.get('modal-new-match').classList.contains('hidden'), false);
  let stagedFileRead = false;
  const stagedFile = {
    name: 'staged.txt',
    async arrayBuffer() {
      stagedFileRead = true;
      return new TextEncoder().encode('ZZZZZ\n').buffer;
    }
  };
  byId.get('cfg-custom-dict').dispatchEvent({ type: 'change', target: { files: [stagedFile] } });
  assert.equal(stagedFileRead, false, 'Selecting a custom dictionary file must stage it without immediately importing');

  const cancelBtn = document
    .querySelectorAll('[data-close="modal-new-match"]')
    .find((b) => b.classList.contains('btn-outlined'));
  assert.ok(cancelBtn, 'Cancel button with data-close="modal-new-match" must exist');
  cancelBtn.click();
  assert.equal(byId.get('modal-new-match').classList.contains('hidden'), true, 'Cancel button must close New Match modal');
  assert.equal(stagedFileRead, false, 'Cancelling New Match modal must discard staged custom dictionary without reading it');

  // Start a 2-player Solo vs AI match
  byId.get('btn-quick-play').click();
  await waitForCondition(() => byId.get('board-grid').children.length === 225);

  // #16: Board cells expose roving tabindex="0" on center cell and Arrow keys move cursor while preserving focus
  const grid = byId.get('board-grid');
  const centerIdx = 7 * 15 + 7;
  const centerCell = grid.children[centerIdx];
  assert.equal(centerCell.getAttribute('tabindex'), '0');
  assert.equal(grid.children[0].getAttribute('tabindex'), '-1');
  centerCell.focus();
  assert.equal(document.activeElement, centerCell);

  // Press ArrowRight -> initializes cursor at center (7,7) H, then ArrowRight again -> moves to (8,7) and preserves focus
  sandbox.dispatchEvent({ type: 'keydown', key: 'ArrowRight', target: document.activeElement, preventDefault() {} });
  assert.equal(byId.get('board-grid').children[7 * 15 + 7].classList.contains('cursor-active'), true);
  assert.equal(document.activeElement.dataset.x, '7');
  assert.equal(document.activeElement.dataset.y, '7');

  sandbox.dispatchEvent({ type: 'keydown', key: 'ArrowRight', target: document.activeElement, preventDefault() {} });
  assert.equal(byId.get('board-grid').children[7 * 15 + 8].classList.contains('cursor-active'), true);
  assert.equal(document.activeElement.dataset.x, '8');
  assert.equal(document.activeElement.dataset.y, '7');

  // Pressing Space while focused on board cell toggles cursor direction H -> V
  sandbox.dispatchEvent({ type: 'keydown', key: ' ', target: document.activeElement, preventDefault() {} });
  assert.equal(byId.get('board-grid').children[7 * 15 + 8].textContent, '↓');
  // Toggle back to H
  sandbox.dispatchEvent({ type: 'keydown', key: ' ', target: document.activeElement, preventDefault() {} });
  assert.equal(byId.get('board-grid').children[7 * 15 + 8].textContent, '→');

  // #17: Placing a tile via click onto the cursor cell advances cursor to the next square (9,7)
  const firstNonBlankIdx = byId.get('rack-row').children.findIndex(
    (c) => !c.classList.contains('is-blank') && !(c.getAttribute('aria-label') || '').includes('Blank')
  );
  assert.ok(firstNonBlankIdx >= 0);
  byId.get('rack-row').children[firstNonBlankIdx].click();
  byId.get('board-grid').children[7 * 15 + 8].click();
  assert.equal(byId.get('board-grid').children[7 * 15 + 8].classList.contains('has-tile'), true);
  assert.equal(byId.get('board-grid').children[7 * 15 + 9].classList.contains('cursor-active'), true, 'Pointer placement on cursor square must advance cursor');

  // Recall draft, then commit a Hint move so Human leads on score before resigning (#15)
  byId.get('btn-recall').click();
  byId.get('btn-hint').click();
  assert.equal(await waitForCondition(() => !byId.get('btn-play').disabled, 80), true, 'The hint must fill in a play');
  byId.get('btn-play').click();
  await waitForCondition(() => byId.get('history-list').children.length >= 1, 60);
  await waitForCondition(() => !byId.get('btn-resign').disabled, 80);

  // Resign as Human (even if ahead on score) -> winner banner MUST credit AI opponent, NOT resigned Human
  byId.get('btn-resign').click();
  await waitForCondition(() => !byId.get('gameover-banner').classList.contains('hidden'), 60);
  const bannerText = byId.get('gameover-banner').textContent;
  assert.doesNotMatch(bannerText, /You wins/i, 'Resigned player must never be announced as winner');
  const statsAfterResign = JSON.parse(localStorage.getItem('cw-browser-stats'));
  assert.equal(statsAfterResign.wins, 0, 'Resigned human player must not be credited a win');

  // #19: 3-player Pass & Play resignation keeps match IN_PROGRESS and prompts privacy handoff to Player 2
  byId.get('btn-back-home').click();
  byId.get('btn-quick-customize').click();
  byId.get('cfg-mode').value = 'PASS_AND_PLAY';
  byId.get('cfg-players').value = '3';
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  await waitForCondition(() => byId.get('scoreboard').children.length === 3, 60);
  byId.get('btn-resign').click();
  await waitForCondition(() => !byId.get('modal-handoff').classList.contains('hidden'), 60);
  assert.match(byId.get('handoff-title').textContent, /Pass to Player 2/i, 'Resigning in 3P Pass & Play must show handoff modal for next human');
  byId.get('btn-handoff-reveal').click();

  // #20: 3-player Solo vs AI resignation triggers AI seat turn automatically
  byId.get('btn-back-home').click();
  byId.get('btn-quick-customize').click();
  byId.get('cfg-mode').value = 'SOLO_AI';
  byId.get('cfg-players').value = '3';
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  await waitForCondition(() => byId.get('scoreboard').children.length === 3 && !byId.get('btn-resign').disabled, 60);
  byId.get('btn-resign').click();
  const aiContinued = await waitForCondition(() => byId.get('history-list').children.length >= 2, 120);
  assert.equal(aiContinued, true, 'Resigning in 3P Solo vs AI must schedule AI turns for remaining bots');

  // Arch #1 & #21: Starting a failing setup (empty custom dict) must NOT flip activeMatchConfig or break current match
  byId.get('btn-back-home').click();
  byId.get('btn-quick-customize').click();
  byId.get('cfg-mode').value = 'PASS_AND_PLAY';
  byId.get('cfg-players').value = '2';
  const emptyDictFile = {
    name: 'empty.txt',
    async arrayBuffer() {
      return new TextEncoder().encode('###\n').buffer;
    }
  };
  byId.get('cfg-custom-dict').dispatchEvent({ type: 'change', target: { files: [emptyDictFile] } });
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  await waitForCondition(() => /Error:/i.test(byId.get('loading-status').textContent), 60);
  assert.match(byId.get('loading-status').textContent, /no valid words/i);
});

test('PR #3 batch 2 UI regressions: Home language lookup, focused button Space/Enter guard, dual start+decay CSS', async () => {
  const { sandbox, byId, document } = await bootApp('');

  // [48] CSS includes layered inset box-shadow for start+decay-danger cells
  assert.match(stylesCss, /\.cell\.is-start\.decay-danger:not\(\.has-tile\):not\(\.bonus-BLOCKED\)/);

  // [42] Home Word Lookup works in selected language (es) before any match is started
  byId.get('home-language-select').value = 'es';
  byId.get('home-language-select').dispatchEvent({ type: 'change', target: byId.get('home-language-select') });
  document.querySelector('[data-home-tab="you"]').click();
  byId.get('btn-tools-lookup').click();
  await waitForCondition(() => !byId.get('modal-lookup').classList.contains('hidden'));
  byId.get('lookup-input').value = 'niño';
  byId.get('lookup-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  const esLookupValid = await waitForCondition(() => byId.get('lookup-result').classList.contains('valid'), 60);
  assert.equal(esLookupValid, true, 'Home Word Lookup should validate Spanish word using selected Home language');
  byId.get('modal-lookup').classList.add('hidden');

  // [40] Space/Enter on a focused button in Match screen must NOT be hijacked by keyboard shortcuts
  byId.get('home-language-select').value = 'en';
  byId.get('home-language-select').dispatchEvent({ type: 'change', target: byId.get('home-language-select') });
  document.querySelector('[data-home-tab="play"]').click();
  byId.get('btn-quick-play').click();
  await waitForCondition(() => byId.get('board-grid').children.length === 225);
  let prevented = false;
  const playBtn = byId.get('btn-play');
  playBtn.focus();
  sandbox.dispatchEvent({
    type: 'keydown',
    key: ' ',
    target: playBtn,
    preventDefault() { prevented = true; }
  });
  assert.equal(prevented, false, 'Space on a focused button must not be prevented by board cursor handler');
});

test('Multiplayer modal wires Online Relay, Direct P2P WebRTC, and Local Tabs transports and ?localroom= invite params', async () => {
  // 1. ?localroom= auto-opens Multiplayer modal on the Local Tabs transport with code prefilled
  const { sandbox: localSandbox, byId: localById } = buildDomFromIndexHtml('?localroom=xy78kp');
  vm.runInNewContext(appJsSource, localSandbox, { filename: 'app.js' });
  await waitForCondition(() => !localById.get('modal-multiplayer').classList.contains('hidden'));
  assert.equal(localById.get('modal-multiplayer').classList.contains('hidden'), false);
  assert.equal(localById.get('mp-tab-local').classList.contains('active'), true);
  assert.equal(localById.get('mp-tab-relay').classList.contains('active'), false);
  assert.equal(localById.get('mp-relay-url-field').classList.contains('hidden'), true);
  assert.equal(localById.get('mp-join-code').value, 'XY78KP');

  // 2. Switching between Relay, Direct P2P WebRTC, and Local Tabs updates setup fields and hosts a Local Tab room
  const { sandbox, byId } = await bootApp('');
  const channels = new Map();
  sandbox.BroadcastChannel = class MockBC {
    constructor(name) {
      this.name = name;
      this.onmessage = null;
      if (!channels.has(name)) channels.set(name, new Set());
      channels.get(name).add(this);
    }
    postMessage() {}
    close() { channels.get(this.name)?.delete(this); }
  };

  byId.get('btn-home-play-friends').click();
  assert.equal(byId.get('modal-multiplayer').classList.contains('hidden'), false);
  assert.equal(byId.get('mp-tab-relay').classList.contains('active'), true);
  assert.equal(byId.get('mp-relay-url-field').classList.contains('hidden'), false);
  assert.equal(byId.get('mp-webrtc-join-wrap').classList.contains('hidden'), true);

  // Switch to Direct P2P (WebRTC)
  byId.get('mp-tab-webrtc').click();
  assert.equal(byId.get('mp-tab-webrtc').classList.contains('active'), true);
  assert.equal(byId.get('mp-relay-url-field').classList.contains('hidden'), true);
  assert.equal(byId.get('mp-join-code-wrap').classList.contains('hidden'), true);
  assert.equal(byId.get('mp-webrtc-join-wrap').classList.contains('hidden'), false);
  assert.match(byId.get('btn-mp-host').textContent, /Direct P2P/i);

  // Switch to Local Tabs and host a room -> transitions into Lobby view
  byId.get('mp-tab-local').click();
  assert.equal(byId.get('mp-tab-local').classList.contains('active'), true);
  assert.equal(byId.get('mp-join-code-wrap').classList.contains('hidden'), false);
  assert.equal(byId.get('mp-webrtc-join-wrap').classList.contains('hidden'), true);

  byId.get('btn-mp-host').click();
  const inLobby = await waitForCondition(() => !byId.get('mp-lobby-view').classList.contains('hidden'));
  assert.equal(inLobby, true, 'Hosting a Local Tab room should enter lobby view');
  assert.match(byId.get('mp-lobby-code').textContent, /^[A-Z0-9]{6}$/);
  assert.equal(byId.get('mp-lobby-code-label').textContent, 'Local Tab Room');
  assert.equal(byId.get('mp-webrtc-handshake-panel').classList.contains('hidden'), true);

  byId.get('btn-mp-leave').click();
  assert.equal(byId.get('modal-multiplayer').classList.contains('hidden'), true);
});

test('Game Rules uses + New Rules, displays accurate board specs, and Ruleset & Custom Board Studio creates/paints/imports/plays/deletes custom rulesets', async () => {
  const { sandbox, byId, document, localStorage } = await bootApp('');

  // 1. Game Rules header button matches Android "+ New Rules" and unified rulesets display accurate board dimensions (e.g., 9×9 Quick Blitz, not hardcoded 15×15)
  assert.match(indexHtml, /id="btn-home-new-rules"[^>]*>\+ New Rules<\/button>/);
  assert.equal(/>\+ Setup<\/button>/.test(indexHtml), false, 'Game Rules must not use + Setup instead of + New Rules');

  // Show all / Show fewer toggle expands built-in rulesets list
  assert.equal(byId.get('btn-home-rulesets-toggle').classList.contains('hidden'), false);
  const collapsedCount = byId.get('home-rulesets-list').children.length;
  byId.get('btn-home-rulesets-toggle').click();
  assert.ok(byId.get('home-rulesets-list').children.length > collapsedCount, 'Show all should reveal remaining rulesets');
  const blitzRulesetCard = byId
    .get('home-rulesets-list')
    .children.find((c) => /Quick Blitz/i.test(c.textContent));
  assert.ok(blitzRulesetCard, 'Expected Quick Blitz in unified Game Rules list');
  assert.match(blitzRulesetCard.textContent, /9×9/, 'Quick Blitz card must show 9×9 dimensions instead of 15×15');
  byId.get('btn-home-rulesets-toggle').click();
  assert.equal(byId.get('home-rulesets-list').children.length, collapsedCount, 'Show fewer should collapse rulesets list');

  // 2. Click "+ New Rules" -> opens Ruleset & Custom Board Studio with live 15x15 grid
  byId.get('btn-home-new-rules').click();
  assert.equal(byId.get('modal-ruleset-editor').classList.contains('hidden'), false);
  assert.equal(byId.get('re-board-grid').children.length, 225);

  // Switch size to 9x9 via Android-matched width/height inputs
  byId.get('re-width').value = '9';
  byId.get('re-width').dispatchEvent({ type: 'change', target: byId.get('re-width') });
  byId.get('re-height').value = '9';
  byId.get('re-height').dispatchEvent({ type: 'change', target: byId.get('re-height') });
  assert.equal(byId.get('re-width').value, '9');
  assert.equal(byId.get('re-height').value, '9');
  assert.equal(byId.get('re-board-grid').children.length, 81);

  // Select Wall brush (■) with default 4-way symmetry and paint corner (0,0) -> paints all 4 corners & promotes to CUSTOM
  const wallBrush = document.querySelector('#re-paint-toolbar [data-brush="BLOCKED"]');
  assert.ok(wallBrush);
  wallBrush.click();
  const topLeftCell = byId.get('re-board-grid').children[0];
  topLeftCell.click();
  assert.equal(byId.get('re-bonus-kind').value, 'CUSTOM');
  assert.equal(byId.get('re-board-grid').children[0].dataset.bonus, 'BLOCKED');
  assert.equal(byId.get('re-board-grid').children[8].dataset.bonus, 'BLOCKED');
  assert.equal(byId.get('re-board-grid').children[8 * 9 + 0].dataset.bonus, 'BLOCKED');
  assert.equal(byId.get('re-board-grid').children[8 * 9 + 8].dataset.bonus, 'BLOCKED');

  // Attempting to paint a wall on center Start Zone (4,4) must keep Start Zone playable
  const centerIdx = 4 * 9 + 4;
  byId.get('re-board-grid').children[centerIdx].click();
  assert.notEqual(byId.get('re-board-grid').children[centerIdx].dataset.bonus, 'BLOCKED');

  // Undo & Redo restore board edits
  assert.equal(byId.get('btn-re-undo').disabled, false);
  byId.get('btn-re-undo').click();
  byId.get('btn-re-undo').click();
  assert.notEqual(byId.get('re-board-grid').children[0].dataset.bonus, 'BLOCKED');
  byId.get('btn-re-redo').click();
  assert.equal(byId.get('re-board-grid').children[0].dataset.bonus, 'BLOCKED');

  // Export ASCII & re-import ASCII pattern
  byId.get('btn-re-export-ascii').click();
  assert.equal(byId.get('re-io-drawer').classList.contains('hidden'), false);
  const exportedAscii = byId.get('re-io-text').value;
  assert.match(exportedAscii, /X/);
  byId.get('btn-re-toggle-import').click();
  byId.get('re-io-text').value = [
    '# Mini Cross (7x7)',
    'X  .  . 3W  .  .  X',
    '. 4L  .  .  . 4L  .',
    '.  . 2L  . 2L  .  .',
    '3W .  . ◎  .  . 3W',
    '.  . 2L  . 2L  .  .',
    '. 4L  .  .  . 4L  .',
    'X  .  . 3W  .  .  X'
  ].join('\n');
  byId.get('btn-re-io-apply').click();
  assert.equal(byId.get('re-width').value, '7');
  assert.equal(byId.get('re-height').value, '7');
  assert.equal(byId.get('re-board-grid').children.length, 49);
  assert.equal(byId.get('re-board-grid').children[0].dataset.bonus, 'BLOCKED');
  assert.equal(byId.get('re-board-grid').children[1 * 7 + 1].dataset.bonus, 'QUADRUPLE_LETTER');

  // Name the custom ruleset, set rack size to 8 & Horizontal Wrap, then Save
  byId.get('re-name').value = 'My Arena 7x7';
  byId.get('re-wrap-h').checked = true;
  byId.get('re-rack-size').value = '8';
  byId.get('re-rack-size').dispatchEvent({ type: 'change', target: byId.get('re-rack-size') });
  byId.get('ruleset-editor-form').dispatchEvent({ type: 'submit', preventDefault() {} });

  assert.equal(byId.get('modal-ruleset-editor').classList.contains('hidden'), true);
  assert.ok(byId.get('quick-play-summary').textContent.startsWith('My Arena 7x7 ('));
  const savedJson = JSON.parse(localStorage.getItem('cw-custom-rulesets'));
  assert.equal(savedJson.length, 1);
  assert.equal(savedJson[0].name, 'My Arena 7x7');
  assert.equal(savedJson[0].width, 7);
  assert.equal(savedJson[0].rackSize, 8);

  // Pin & unpin custom ruleset card on Home
  const savedId = savedJson[0].id;
  const pinBtn = byId.get('home-rulesets-list').querySelector(`[data-pin-ruleset="${savedId}"]`);
  assert.ok(pinBtn, 'Custom ruleset card should expose Pin action button');
  pinBtn.click();
  assert.equal(JSON.parse(localStorage.getItem('cw-pinned-rulesets')).includes(savedId), true);

  // Quick Play launches a real 7x7 custom board match with 8-tile rack and painted walls
  byId.get('btn-quick-play').click();
  const customMatchReady = await waitForCondition(() =>
    !byId.get('screen-match').classList.contains('hidden') &&
    byId.get('board-grid').children.length === 49 &&
    byId.get('rack-row').children.length === 8
  );
  assert.equal(customMatchReady, true, 'Quick Play should launch the saved custom ruleset & painted board');
  assert.equal(byId.get('board-grid').children[0].classList.contains('bonus-BLOCKED'), true);
  assert.equal(byId.get('board-grid').children[1 * 7 + 1].classList.contains('bonus-QUADRUPLE_LETTER'), true);

  // Return Home and delete the custom ruleset -> reverts active selection cleanly to Standard
  byId.get('btn-back-home').click();
  const delBtn = byId.get('home-rulesets-list').querySelector(`[data-delete-ruleset="${savedId}"]`);
  assert.ok(delBtn, 'Custom ruleset card should expose Delete action button');
  delBtn.click();
  assert.equal(JSON.parse(localStorage.getItem('cw-custom-rulesets')).length, 0);
  assert.ok(byId.get('quick-play-summary').textContent.startsWith('Standard 15×15 ('));

  // Escape closes Ruleset Editor modal cleanly
  byId.get('btn-home-new-rules').click();
  assert.equal(byId.get('modal-ruleset-editor').classList.contains('hidden'), false);
  sandbox.dispatchEvent({ type: 'keydown', key: 'Escape', target: document.body, preventDefault() {} });
  assert.equal(byId.get('modal-ruleset-editor').classList.contains('hidden'), true);
});

test('Ruleset Editor matches Android ranges, controls, presets, languages, clock, density, shifty, challenge, and tile ratios', async () => {
  const { byId, document, localStorage } = await bootApp('');

  // Open Ruleset Editor
  byId.get('btn-home-new-rules').click();
  assert.equal(byId.get('modal-ruleset-editor').classList.contains('hidden'), false);

  // 1. Exact Android numeric range attributes (4..100 board, 12..10000 bag, 20..10000 bag slider, 3..12 rack, 15..300s clock, 3..60 min chess)
  assert.equal(byId.get('re-width').getAttribute('min'), '4');
  assert.equal(byId.get('re-width').getAttribute('max'), '100');
  assert.equal(byId.get('re-width-slider').getAttribute('min'), '4');
  assert.equal(byId.get('re-width-slider').getAttribute('max'), '100');
  assert.equal(byId.get('re-height').getAttribute('min'), '4');
  assert.equal(byId.get('re-height').getAttribute('max'), '100');
  assert.equal(byId.get('re-manual-bag').getAttribute('min'), '12');
  assert.equal(byId.get('re-manual-bag').getAttribute('max'), '10000');
  assert.equal(byId.get('re-manual-bag-slider').getAttribute('min'), '20');
  assert.equal(byId.get('re-manual-bag-slider').getAttribute('max'), '10000');
  assert.equal(byId.get('re-rack-size').getAttribute('min'), '3');
  assert.equal(byId.get('re-rack-size').getAttribute('max'), '12');
  assert.equal(byId.get('re-per-turn-slider').getAttribute('min'), '15');
  assert.equal(byId.get('re-per-turn-slider').getAttribute('max'), '300');
  assert.equal(byId.get('re-per-turn-slider').getAttribute('step'), '15');
  assert.equal(byId.get('re-chess-minutes-slider').getAttribute('min'), '3');
  assert.equal(byId.get('re-chess-minutes-slider').getAttribute('max'), '60');

  // Non-Android diverged controls must NOT exist
  assert.equal(byId.has('re-full-rack-bonus'), false);
  assert.equal(byId.has('re-min-swap'), false);
  assert.equal(byId.has('re-handicap-blank'), false);
  assert.equal(byId.has('re-shifty-interval'), false);
  assert.equal(indexHtml.includes('data-re-size='), false);

  // 2. 1-Tap Featured Presets strip loads presets (including 9x9 Quick Blitz and multi-language Bilingual)
  assert.ok(byId.get('re-presets-strip').children.length >= 6);
  const blitzChip = byId.get('re-presets-strip').children.find((b) => /Quick Blitz/i.test(b.textContent));
  assert.ok(blitzChip, 'Featured presets strip must include Quick Blitz');
  blitzChip.click();
  assert.equal(byId.get('re-width').value, '9');
  assert.equal(byId.get('re-height').value, '9');
  assert.equal(byId.get('re-board-grid').children.length, 81);

  // 3. Board dimensions support 4x4 min and >25x25 large canvas up to 100x100 + precision coordinate setter
  byId.get('re-width').value = '4';
  byId.get('re-width').dispatchEvent({ type: 'change', target: byId.get('re-width') });
  byId.get('re-height').value = '4';
  byId.get('re-height').dispatchEvent({ type: 'change', target: byId.get('re-height') });
  assert.equal(byId.get('re-board-grid').children.length, 16);
  assert.equal(byId.get('btn-re-width-dec').disabled, true);

  byId.get('re-width').value = '40';
  byId.get('re-width').dispatchEvent({ type: 'change', target: byId.get('re-width') });
  byId.get('re-height').value = '40';
  byId.get('re-height').dispatchEvent({ type: 'change', target: byId.get('re-height') });
  assert.equal(byId.get('re-board-grid').classList.contains('hidden'), true);
  assert.equal(byId.get('re-board-canvas').classList.contains('hidden'), false);
  byId.get('btn-re-coord-x-inc').click();
  byId.get('btn-re-coord-apply').click();
  assert.equal(byId.get('re-bonus-kind').value, 'CUSTOM');

  // Return to 15x15 for remaining feature tests
  const stdChip = byId.get('re-presets-strip').children.find((b) => b.dataset.rePresetId === 'STANDARD');
  assert.ok(stdChip);
  stdChip.click();
  assert.equal(byId.get('re-width').value, '15');

  // 4. Multi-language chip selection reveals split-digraphs toggle when >1 language selected
  assert.equal(byId.get('re-split-digraphs-row').classList.contains('hidden'), true);
  const esChip = byId.get('re-languages-grid').children.find((b) => b.dataset.reLang === 'es');
  assert.ok(esChip, 'Spanish chip should exist in Languages grid');
  esChip.click();
  assert.equal(byId.get('re-split-digraphs-row').classList.contains('hidden'), false);
  byId.get('re-split-digraphs').checked = true;
  byId.get('re-split-digraphs').dispatchEvent({ type: 'change', target: byId.get('re-split-digraphs') });

  // 5. Match Clock modes & Android sliders (PER_TURN 15..300s, CHESS_CLOCK 3..60 min + overtime policy)
  const perTurnBtn = document.querySelector('[data-clock-mode="PER_TURN"]');
  perTurnBtn.click();
  assert.equal(byId.get('re-clock-per-turn').classList.contains('hidden'), false);
  assert.equal(byId.get('re-clock-chess').classList.contains('hidden'), true);
  byId.get('re-per-turn-slider').value = '135';
  byId.get('re-per-turn-slider').dispatchEvent({ type: 'input', target: byId.get('re-per-turn-slider') });
  assert.match(byId.get('re-turn-seconds-label').textContent, /135s/);

  const chessBtn = document.querySelector('[data-clock-mode="CHESS_CLOCK"]');
  chessBtn.click();
  assert.equal(byId.get('re-clock-chess').classList.contains('hidden'), false);
  byId.get('re-chess-minutes-slider').value = '45';
  byId.get('re-chess-minutes-slider').dispatchEvent({ type: 'input', target: byId.get('re-chess-minutes-slider') });
  assert.match(byId.get('re-chess-minutes-label').textContent, /45 min/);
  document.querySelector('[data-overtime-policy="FORFEIT_ON_EXPIRY"]').click();

  // 6. Handicap Blank toggle (50 pts) + Shifty Board toggle, interval chips 2/3/4/5/6, lines/rings invariant & ring placement
  byId.get('re-handicap-blank-enabled').checked = true;
  byId.get('re-handicap-blank-enabled').dispatchEvent({ type: 'change', target: byId.get('re-handicap-blank-enabled') });
  assert.match(byId.get('re-handicap-blank-label').textContent, /50\+ pts/);

  assert.equal(byId.get('re-shifty-options').classList.contains('hidden'), true);
  byId.get('re-shifty-enabled').checked = true;
  byId.get('re-shifty-enabled').dispatchEvent({ type: 'change', target: byId.get('re-shifty-enabled') });
  assert.equal(byId.get('re-shifty-options').classList.contains('hidden'), false);
  document.querySelector('[data-shifty-interval="5"]').click();
  // Turning off Line Shifts automatically turns ON Ring Rotations (Android invariant)
  byId.get('re-shifty-lines').checked = false;
  byId.get('re-shifty-lines').dispatchEvent({ type: 'change', target: byId.get('re-shifty-lines') });
  assert.equal(byId.get('re-shifty-rings').checked, true);
  assert.equal(byId.get('re-shifty-ring-placement').classList.contains('hidden'), false);
  document.querySelector('[data-ring-center="true"]').click();

  // 7. Random Bonus Density sliders & Reset Density
  byId.get('re-bonus-kind').value = 'SYMMETRIC_RANDOM';
  byId.get('re-bonus-kind').dispatchEvent({ type: 'change', target: byId.get('re-bonus-kind') });
  assert.equal(byId.get('re-random-controls').classList.contains('hidden'), false);
  byId.get('re-density-dl').value = '25';
  byId.get('re-density-dl').dispatchEvent({ type: 'input', target: byId.get('re-density-dl') });
  assert.match(byId.get('re-density-dl-label').textContent, /2L: 25%/);
  byId.get('btn-re-density-reset').click();
  assert.match(byId.get('re-density-dl-label').textContent, /2L: 11%/);

  // 8. Tile Bag (up to 10,000), Rack Size (up to 12), and Tile Ratios preset + Individual Tile Studio
  byId.get('re-auto-bag').checked = false;
  byId.get('re-auto-bag').dispatchEvent({ type: 'change', target: byId.get('re-auto-bag') });
  byId.get('re-manual-bag').value = '2500';
  byId.get('re-manual-bag').dispatchEvent({ type: 'change', target: byId.get('re-manual-bag') });
  byId.get('re-rack-size').value = '12';
  byId.get('re-rack-size').dispatchEvent({ type: 'change', target: byId.get('re-rack-size') });
  document.querySelector('[data-ratio-preset="VOWEL_BOOST"]').click();
  assert.equal(byId.get('re-custom-ratios-toggle').checked, true);
  byId.get('btn-re-toggle-tile-studio').click();
  assert.equal(byId.get('re-tile-studio-drawer').classList.contains('hidden'), false);
  assert.ok(byId.get('re-tile-studio-list').children.length > 20);

  // 9. Challenge Policy (hidden when Free-Play Honor Rules ON) & Override Lock
  document.querySelector('[data-challenge-policy="FIVE_POINT_PENALTY"]').click();
  byId.get('re-override-lock').checked = true;
  byId.get('re-override-lock').dispatchEvent({ type: 'change', target: byId.get('re-override-lock') });
  byId.get('re-free-play').checked = true;
  byId.get('re-free-play').dispatchEvent({ type: 'change', target: byId.get('re-free-play') });
  assert.equal(byId.get('re-challenge-policy-group').classList.contains('hidden'), true);
  byId.get('re-free-play').checked = false;
  byId.get('re-free-play').dispatchEvent({ type: 'change', target: byId.get('re-free-play') });
  assert.equal(byId.get('re-challenge-policy-group').classList.contains('hidden'), false);

  // 10. Save & inspect serialized Android-parity custom ruleset
  byId.get('re-name').value = 'Android Parity Pro';
  byId.get('ruleset-editor-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  const saved = JSON.parse(localStorage.getItem('cw-custom-rulesets'))[0];
  assert.equal(saved.name, 'Android Parity Pro');
  assert.deepEqual(saved.languageCodes, ['en', 'es']);
  assert.equal(saved.splitDigraphsInMixedLanguage, true);
  assert.equal(saved.clockMode, 'CHESS_CLOCK');
  assert.equal(saved.chessTotalSeconds, 45 * 60);
  assert.equal(saved.overtimePolicy, 'FORFEIT_ON_EXPIRY');
  assert.equal(saved.handicapBlankDeficit, 50);
  assert.equal(saved.shiftyIntervalTurns, 5);
  assert.equal(saved.shiftyLineShiftsEnabled, false);
  assert.equal(saved.shiftyRingRotationEnabled, true);
  assert.equal(saved.shiftyRingCenterOnly, true);
  assert.equal(saved.targetTileBagSize, 2500);
  assert.equal(saved.rackSize, 12);
  assert.equal(saved.challengePolicy, 'FIVE_POINT_PENALTY');
  assert.equal(saved.overrideLock, true);
  assert.ok(Array.isArray(saved.customTileDistribution) && saved.customTileDistribution.length > 20);
});

test('WASM aligns with Android across Shifty, Theme, Co-op, Item, Free-for-All, Growing Board, Progress Elo, and Display Accessibility', async () => {
  // 1. Copy parity: Growing Board says 5×5 to 51×51 (not 15×15)
  assert.equal(indexHtml.includes('5×5 to 15×15'), false, 'index.html must not contain stale 5×5 to 15×15 copy');
  assert.equal(indexHtml.includes('5×5 to 51×51'), true, 'index.html should describe Growing Board up to 51×51');

  const { byId, document, localStorage } = await bootApp('');

  // 2. Progress tab renders Estimated Elo: 1200 pill
  document.querySelector('[data-home-tab="you"]').click();
  assert.match(byId.get('stat-elo').textContent, /1200/);
  document.querySelector('[data-home-tab="play"]').click();

  // 3. Display & Accessibility: System theme, Easy-Read toggle, Accessibility Presets, Text Scale 150%, Reduce Motion
  byId.get('btn-display').click();
  byId.get('display-theme-system').click();
  assert.equal(localStorage.getItem('cw-theme'), 'system', 'System theme button should persist system preference');
  assert.equal(byId.get('display-theme-system').classList.contains('active'), true);

  const lowVisionPreset = document.querySelector('[data-display-preset="LOW_VISION"]');
  assert.ok(lowVisionPreset, 'Expected Low Vision accessibility preset button');
  lowVisionPreset.click();
  assert.equal(document.documentElement.style.getPropertyValue('--ui-font-scale'), '1.5');
  assert.equal(document.documentElement.dataset.highContrast, 'true');
  assert.equal(JSON.parse(localStorage.getItem('cw-display-prefs')).readingFont, 'HYPERLEGIBLE');
  assert.equal(JSON.parse(localStorage.getItem('cw-display-prefs')).bonusPatterns, true);
  assert.equal(JSON.parse(localStorage.getItem('cw-display-prefs')).showCoords, true);

  byId.get('display-easy-read').checked = true;
  byId.get('display-easy-read').dispatchEvent({ type: 'change', target: byId.get('display-easy-read') });
  assert.equal(document.documentElement.dataset.reduceMotion, 'true');
  assert.equal(JSON.parse(localStorage.getItem('cw-display-prefs')).reduceMotion, true);
  byId.get('modal-display').classList.add('hidden');

  // 4. Theme Mode: focused launch hides #mode-tabs and #cfg-custom-dict-field, uses Android 9/10/11 rack size (default 10), live custom word count, launches 11-tile rack
  document.querySelector('[data-launch-mode="THEME_MODE"]').click();
  assert.equal(byId.get('mode-tabs').classList.contains('hidden'), true, 'Focused mode setup hides mode category tabs');
  assert.equal(byId.get('cfg-custom-dict-field').classList.contains('hidden'), true, 'Theme Mode hides irrelevant custom dictionary upload');
  assert.equal(byId.get('cfg-theme-rack').value, '10', 'Theme Mode rack size defaults to 10 (Android)');
  assert.equal(indexHtml.includes('<option value="7">7 Tiles'), false, 'Theme Mode should not offer 7-tile rack');
  byId.get('cfg-theme-category').value = 'CUSTOM';
  byId.get('cfg-theme-category').dispatchEvent({ type: 'change', target: byId.get('cfg-theme-category') });
  byId.get('cfg-custom-theme-words').value = 'APPLE BANANA CHERRY';
  byId.get('cfg-custom-theme-words').dispatchEvent({ type: 'input', target: byId.get('cfg-custom-theme-words') });
  assert.match(byId.get('cfg-custom-theme-count').textContent, /3 \/ 15 words/, 'Should show < 15 words requirement');
  byId.get('cfg-custom-theme-words').value = 'APPLE BANANA CHERRY DATE ELDER FIG GRAPE HONEYDEW KIWI LEMON MANGO NECTARINE ORANGE PAPAYA QUINCE';
  byId.get('cfg-custom-theme-words').dispatchEvent({ type: 'input', target: byId.get('cfg-custom-theme-words') });
  assert.match(byId.get('cfg-custom-theme-count').textContent, /15 unique custom words ready/, 'Should confirm 15+ unique words ready');
  byId.get('cfg-custom-theme-words').value = '';
  byId.get('cfg-custom-theme-words').dispatchEvent({ type: 'input', target: byId.get('cfg-custom-theme-words') });
  byId.get('cfg-theme-category').value = 'FOODS';
  byId.get('cfg-theme-category').dispatchEvent({ type: 'change', target: byId.get('cfg-theme-category') });
  byId.get('cfg-theme-rack').value = '11';
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  const themeLoaded = await waitForCondition(() =>
    !byId.get('screen-match').classList.contains('hidden') &&
    byId.get('rack-row').children.length === 11
  );
  assert.equal(themeLoaded, true, 'Theme Mode should launch with 11-tile rack when selected');
  byId.get('btn-back-home').click();

  // 5. Co-op Crossword: defaults to 350 pts, hides #cfg-players-field, strictly enforces 2 seats even if cfg-players is 4
  document.querySelector('[data-launch-mode="COOP_CROSSWORD"]').click();
  assert.equal(byId.get('cfg-coop-target').value, '350', 'Co-op Crossword defaults to 350 pts (Android)');
  assert.equal(byId.get('cfg-players-field').classList.contains('hidden'), true, 'Co-op Crossword hides player count selector');
  byId.get('cfg-players').value = '4';
  byId.get('cfg-coop-target').value = '500';
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  const coopLoaded = await waitForCondition(() =>
    !byId.get('screen-match').classList.contains('hidden') &&
    byId.get('scoreboard').children.length === 2
  );
  assert.equal(coopLoaded, true, 'Co-op Crossword must always launch with exactly 2 seats');
  assert.match(byId.get('mode-hud').textContent, /500/);
  byId.get('btn-back-home').click();

  // 6. Shifty Mode: focused setup shows Shifty config, interval balance warning on 4 (divisible by 2P), enforces lines || rings, launches 9×9 board
  document.querySelector('[data-launch-mode="SHIFTY"]').click();
  assert.match(byId.get('new-match-title').textContent, /Shifty Mode Setup/);
  assert.equal(byId.get('cfg-shifty-section').classList.contains('hidden'), false);
  byId.get('cfg-players').value = '2';
  byId.get('cfg-players').dispatchEvent({ type: 'change', target: byId.get('cfg-players') });
  document.querySelector('[data-cfg-shifty-interval="4"]').click();
  assert.equal(byId.get('cfg-shifty-balance-warn').classList.contains('hidden'), false, 'Interval 4 with 2P should show balance warning');
  document.querySelector('[data-cfg-shifty-interval="3"]').click();
  assert.equal(byId.get('cfg-shifty-balance-warn').classList.contains('hidden'), true, 'Interval 3 with 2P should clear balance warning');
  // Turning off Line Shifts auto-enables Ring Rotations and reveals ring placement
  byId.get('cfg-shifty-lines').checked = false;
  byId.get('cfg-shifty-lines').dispatchEvent({ type: 'change', target: byId.get('cfg-shifty-lines') });
  assert.equal(byId.get('cfg-shifty-rings').checked, true);
  assert.equal(byId.get('cfg-shifty-ring-placement').classList.contains('hidden'), false);
  byId.get('cfg-shifty-size').value = '9';
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  const shiftyLoaded = await waitForCondition(() =>
    !byId.get('screen-match').classList.contains('hidden') &&
    byId.get('board-grid').children.length === 81
  );
  assert.equal(shiftyLoaded, true, 'Shifty Mode should launch 9×9 (81-cell) board');
  byId.get('btn-back-home').click();

  // 7. Item Mode hides Match Type, offers 9/11/15 sizes, and exposes expandable 29-item Vault; Free-for-All hides match-type and supports 11, 15, GROWING
  document.querySelector('[data-launch-mode="ITEM_MODE"]').click();
  assert.equal(byId.get('cfg-match-type-field').classList.contains('hidden'), true, 'Item Mode hides Match Type (always Human + AI bots)');
  assert.equal(byId.get('cfg-item-vault-section').classList.contains('hidden'), false, 'Item Mode shows expandable Item Vault');
  assert.equal(byId.get('cfg-item-vault-list').classList.contains('hidden'), true, 'Item Vault starts collapsed');
  byId.get('btn-cfg-item-vault-toggle').click();
  assert.equal(byId.get('cfg-item-vault-list').classList.contains('hidden'), false, 'Clicking Item Vault toggle expands list');
  assert.equal(byId.get('cfg-item-vault-list').children.length, 29, 'Item Vault lists all 29 tactical items');
  const itemSizeValues = byId.get('cfg-board-size').children.map((o) => o.value);
  assert.deepEqual(itemSizeValues, ['9', '11', '15'], 'Item Mode should offer Android 9/11/15 board sizes');
  byId.get('modal-new-match').classList.add('hidden');

  document.querySelector('[data-launch-mode="FREE_FOR_ALL"]').click();
  assert.equal(byId.get('cfg-match-type-field').classList.contains('hidden'), true, 'Free-for-All hides Match Type');
  const ffaSizeValues = byId.get('cfg-board-size').children.map((o) => o.value);
  assert.deepEqual(ffaSizeValues, ['11', '15', 'GROWING'], 'Free-for-All offers Blitz 11×11, Standard 15×15, and Growing Board');
  byId.get('cfg-board-size').value = 'GROWING';
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  const ffaGrowingLoaded = await waitForCondition(() =>
    !byId.get('screen-match').classList.contains('hidden') &&
    byId.get('board-grid').children.length === 25 &&
    /Growing/i.test(byId.get('active-ruleset-pill').textContent)
  );
  assert.equal(ffaGrowingLoaded, true, 'Free-for-All with Growing Board format should launch 5×5 FFA_GROWING');
  byId.get('btn-back-home').click();

  // 8. Growing Board setup shows Milestones strip (5×5 → 51×51), 3 variants, Cooperative Show All Racks, and Competitive AI Bot Seats (0..N-1)
  document.querySelector('[data-launch-mode="GROWING_SOLO"]').click();
  assert.equal(byId.get('cfg-growing-milestones-section').classList.contains('hidden'), false, 'Growing Board shows Milestones preview');
  assert.match(byId.get('cfg-growing-milestones-strip').textContent, /5×5/);
  assert.match(byId.get('cfg-growing-milestones-strip').textContent, /51×51/);
  assert.equal(byId.get('mode-cards-grid').children.length, 3, 'Growing Board setup shows Solo, Cooperative, Competitive variants');
  const coopVariantCard = byId.get('mode-cards-grid').children.find((c) => /Cooperative/i.test(c.textContent));
  assert.ok(coopVariantCard, 'Expected Cooperative Growing Board variant card');
  coopVariantCard.click();
  assert.equal(byId.get('cfg-ai-section').classList.contains('hidden'), true, 'Growing Cooperative hides AI opponent controls');
  assert.equal(byId.get('cfg-growing-show-racks-field').classList.contains('hidden'), false, 'Growing Cooperative shows Show All Racks toggle');
  byId.get('cfg-growing-show-all-racks').checked = true;
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  const gbCoopLoaded = await waitForCondition(() => {
    const strip = byId.get('mode-hud').querySelector('.teammate-racks-strip');
    return !byId.get('screen-match').classList.contains('hidden') &&
      byId.get('board-grid').children.length === 25 &&
      Boolean(strip) &&
      strip.children.length > 0;
  });
  assert.equal(gbCoopLoaded, true, 'Growing Cooperative with Show All Racks should render teammate racks strip');
  const toggleRacksBtn = byId.get('mode-hud').querySelectorAll('button').find((b) => b.id === 'btn-gb-toggle-all-racks');
  assert.ok(toggleRacksBtn, 'Expected live Show All Racks toggle button in Growing Board HUD');
  toggleRacksBtn.click();
  const racksHidden = await waitForCondition(() =>
    !byId.get('mode-hud').querySelector('.teammate-racks-strip')
  );
  assert.equal(racksHidden, true, 'Clicking live Show All Racks toggle should hide teammate racks strip');
  byId.get('btn-back-home').click();

  // Competitive Growing Board: mixed Human + AI Bot Seats (0..N-1)
  document.querySelector('[data-launch-mode="GROWING_SOLO"]').click();
  const compVariantCard = byId.get('mode-cards-grid').children.find((c) => /Competitive/i.test(c.textContent));
  assert.ok(compVariantCard, 'Expected Competitive Growing Board variant card');
  compVariantCard.click();
  assert.equal(byId.get('cfg-match-type-field').classList.contains('hidden'), true, 'Growing Competitive uses AI Bot Seats instead of Match Type');
  assert.equal(byId.get('cfg-growing-ai-count-field').classList.contains('hidden'), false, 'Growing Competitive shows AI Bot Seats selector');
  byId.get('cfg-players').value = '3';
  byId.get('cfg-players').dispatchEvent({ type: 'change', target: byId.get('cfg-players') });
  const botSeatOptions = byId.get('cfg-growing-ai-count').children.map((o) => o.value);
  assert.deepEqual(botSeatOptions, ['0', '1', '2'], '3-player Competitive Growing Board offers 0, 1, or 2 AI bots');
  byId.get('cfg-growing-ai-count').value = '0';
  byId.get('cfg-growing-ai-count').dispatchEvent({ type: 'change', target: byId.get('cfg-growing-ai-count') });
  assert.equal(byId.get('cfg-ai-section').classList.contains('hidden'), true, '0 AI bots hides AI difficulty/style controls');
  byId.get('cfg-growing-ai-count').value = '1';
  byId.get('cfg-growing-ai-count').dispatchEvent({ type: 'change', target: byId.get('cfg-growing-ai-count') });
  assert.equal(byId.get('cfg-ai-section').classList.contains('hidden'), false, '1 AI bot shows AI difficulty/style controls');
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  const gbCompLoaded = await waitForCondition(() =>
    !byId.get('screen-match').classList.contains('hidden') &&
    byId.get('scoreboard').children.length === 3
  );
  assert.equal(gbCompLoaded, true, '3-player Growing Competitive with 1 AI bot should launch 3 seats');
  const seatTexts = byId.get('scoreboard').children.map((c) => c.textContent);
  assert.equal(seatTexts.filter((t) => /AI/i.test(t)).length, 1, 'Exactly 1 seat should be an AI bot');
});

test('WASM styles.css satisfies WCAG 2.1 AA/AAA contrast, bold @font-face synthesis, and focus-visible rules', () => {
  const css = stylesCss;

  // 1. Bundled static TTF @font-face rules must NOT declare variable weight ranges (which block browser faux-bold)
  assert.doesNotMatch(css, /@font-face\s*\{[^}]*font-weight:\s*\d+\s+\d+/i, 'Static bundled fonts must declare single font-weight: 400 so bold synthesis works');
  assert.match(css, /:focus-visible\s*\{[^}]*outline:/, 'Global :focus-visible outline must be defined for WCAG 2.4.7');
  assert.match(css, /\.cell\s*\{[^}]*container-type:\s*inline-size/, 'Board cells must use container-type: inline-size for proportional scaling across grid sizes');
  assert.doesNotMatch(css, /background:\s*var\(--surface\)/, 'Undefined var(--surface) must not be used');

  // Helper to parse CSS custom properties from a selector block
  const extractVars = (selectorRegex) => {
    const m = css.match(selectorRegex);
    assert.ok(m, `Missing CSS block for ${selectorRegex}`);
    const vars = {};
    for (const [, k, v] of m[1].matchAll(/(--[a-z0-9-]+)\s*:\s*([^;]+);/gi)) {
      vars[k.trim()] = v.trim();
    }
    return vars;
  };
  const lum = (hex) => {
    const clean = hex.replace('#', '');
    const ch = [0, 2, 4].map((i) => {
      const v = parseInt(clean.slice(i, i + 2), 16) / 255;
      return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    });
    return 0.2126 * ch[0] + 0.7152 * ch[1] + 0.0722 * ch[2];
  };
  const contrast = (h1, h2) => {
    const l1 = lum(h1);
    const l2 = lum(h2);
    return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
  };

  const dark = extractVars(/:root\s*\{([\s\S]*?)\n\}/);
  const light = { ...dark, ...extractVars(/\[data-theme="light"\]\s*\{([\s\S]*?)\n\}/) };
  const hcDark = { ...dark, ...extractVars(/\[data-high-contrast="true"\]\s*\{([\s\S]*?)\n\}/) };
  const hcLight = { ...light, ...extractVars(/\[data-theme="light"\]\[data-high-contrast="true"\]\s*\{([\s\S]*?)\n\}/) };

  // Bonus ink tokens must all be defined and >= 7:1 AAA
  for (const key of ['tw', 'dw', 'tl', 'dl', 'ql']) {
    const bg = dark[`--bonus-${key}`];
    const fg = dark[`--bonus-${key}-ink`];
    assert.ok(bg && fg, `Bonus token --bonus-${key} and --bonus-${key}-ink must be defined`);
    assert.ok(contrast(bg, fg) >= 7.0, `Bonus ${key} contrast must be >= 7.0:1`);
  }

  for (const [schemeName, s] of [['dark', dark], ['light', light], ['hcDark', hcDark], ['hcLight', hcLight]]) {
    // Gridlock states: text >= 7.0 AAA, points >= 7.0 AAA, directional bar vs fill >= 3.0 WCAG 1.4.11
    for (const kind of ['base', 'horiz', 'vert', 'both']) {
      const bg = s[`--gl-${kind}-bg`];
      const ink = s[`--gl-${kind}-ink`];
      const pts = s[`--gl-${kind}-pts`];
      assert.ok(contrast(bg, ink) >= 7.0, `${schemeName} Gridlock ${kind} letter contrast (${contrast(bg, ink).toFixed(2)}) < 7.0`);
      assert.ok(contrast(bg, pts) >= 7.0, `${schemeName} Gridlock ${kind} points contrast (${contrast(bg, pts).toFixed(2)}) < 7.0`);
      if (kind !== 'base') {
        const accent = s[`--gl-${kind}-accent`];
        assert.ok(contrast(bg, accent) >= 3.0, `${schemeName} Gridlock ${kind} directional bar contrast (${contrast(bg, accent).toFixed(2)}) < 3.0`);
      }
    }
    // Control borders >= 3.0 vs panel and surface-variant
    assert.ok(contrast(s['--control-border'], s['--bg-panel']) >= 3.0, `${schemeName} --control-border vs --bg-panel < 3.0`);
    assert.ok(contrast(s['--control-border'], s['--surface-variant']) >= 3.0, `${schemeName} --control-border vs --surface-variant < 3.0`);
    // Grid lines >= 3.0 vs empty cells
    assert.ok(contrast(s['--grid-line'], s['--bg-cell']) >= 3.0, `${schemeName} --grid-line vs --bg-cell < 3.0`);
    // Territory borders >= 3.0 vs empty cells
    for (let i = 0; i < 4; i++) {
      assert.ok(contrast(s[`--territory-${i}`], s['--bg-cell']) >= 3.0, `${schemeName} --territory-${i} vs --bg-cell < 3.0`);
    }
  }
});

test('Gridlock renders high-contrast 5x5 perimeter arrows, 10x10 nudge controls, word spotlight, and Slate Dark blank adaptation', async () => {
  const { byId, document } = await bootApp('');

  // Verify blank tile ink adapts dynamically to SLATE_DARK tile theme vs CLASSIC_IVORY
  byId.get('btn-home-display').click();
  const slateBtn = byId.get('display-tile-themes').querySelector('[data-tile-theme-id="SLATE_DARK"]');
  assert.ok(slateBtn, 'Expected SLATE_DARK tile theme button');
  slateBtn.click();
  assert.equal(document.documentElement.style.getPropertyValue('--tile-blank-ink'), '#8cd3ff', 'Dark tile theme must use bright blank ink');
  const ivoryBtn = byId.get('display-tile-themes').querySelector('[data-tile-theme-id="CLASSIC_IVORY"]');
  ivoryBtn.click();
  assert.equal(document.documentElement.style.getPropertyValue('--tile-blank-ink'), '#004c8c', 'Light tile theme must use dark cobalt blank ink');
  byId.get('modal-display').classList.add('hidden');

  // Launch 5x5 Daily Gridlock via Setup Modal
  byId.get('btn-quick-customize').click();
  const dailyTab = byId.get('mode-tabs').children.find((t) => t.dataset.cat === 'DAILY' || /Daily/i.test(t.textContent));
  assert.ok(dailyTab, 'Expected Daily tab in Game Modes Hub');
  dailyTab.click();
  const glCard = byId.get('mode-cards-grid').children.find((c) => /Gridlock/i.test(c.textContent));
  assert.ok(glCard, 'Expected Gridlock mode card');
  glCard.click();
  byId.get('cfg-gridlock-size').value = 'GRIDLOCK_SMALL';
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });

  const gl5Loaded = await waitForCondition(() =>
    !byId.get('screen-match').classList.contains('hidden') &&
    byId.get('gridlock-stage').querySelectorAll('.gl-cell').length === 25
  );
  assert.equal(gl5Loaded, true, '5x5 Gridlock should render 25 .gl-cell elements');
  assert.equal(byId.get('board-coord-shell').classList.contains('hidden'), true, 'Board coordinate shell must stay hidden in Gridlock');
  assert.doesNotMatch(byId.get('topbar-bag-text').textContent, /0 tiles left/, 'Gridlock header must not show misleading 0 tiles left');
  assert.ok(byId.get('gridlock-stage').querySelector('.gl-legend'), 'Gridlock must render visual Across/Down/Crossing legend');
  assert.equal(byId.get('gridlock-stage').querySelectorAll('.gl-arrow-btn').length, 20, '5x5 Gridlock should render 20 perimeter shift arrows');
  assert.equal(byId.get('gridlock-stage').querySelectorAll('.gl-nudge-btn').length, 0, '5x5 Gridlock uses perimeter arrows instead of nudge bar');
  assert.ok(byId.get('gridlock-stage').querySelector('.gl-words-strip'), 'Gridlock should render inline Words Formed strip');
  assert.equal(byId.get('commentary-panel').classList.contains('hidden'), true, 'Gridlock must hide #commentary-panel so Words Formed is not duplicated');
  assert.equal(byId.get('commentary-body').children.length, 0, 'Gridlock must not render duplicate word chips inside #commentary-body');
  assert.equal(byId.get('history-panel').classList.contains('hidden'), true, 'Gridlock must hide irrelevant Turn Log panel');
  assert.equal(byId.get('scoreboard').classList.contains('hidden'), true, 'Gridlock must hide redundant single-seat scoreboard (score is in #mode-hud)');
  assert.equal(byId.get('btn-bag').classList.contains('hidden'), true, 'Gridlock must hide irrelevant Tile Bag / Turn Log topbar button');
  assert.equal(byId.get('action-bar').classList.contains('hidden'), true, 'Gridlock must hide empty Play/Pass/Swap action bar');
  assert.doesNotMatch(byId.get('mode-hud').textContent, /Shifts:/, 'Gridlock #mode-hud must not duplicate Shifts already shown in topbar');
  assert.doesNotMatch(byId.get('mode-hud').textContent, /\bWords\b/, 'Gridlock #mode-hud must not duplicate word count already shown in topbar & Words Formed header');

  // Verify Gridlock shift arrow & nudge buttons use distinct high-contrast control tokens + rounded pill shape (not tile styling)
  const glArrowRule = stylesCss.match(/\.gl-arrow-btn\s*\{([^}]*)\}/);
  assert.ok(glArrowRule, 'Expected .gl-arrow-btn rule in styles.css');
  assert.match(glArrowRule[1], /background:\s*var\(--gl-ctrl-bg\)/, 'Gridlock arrow buttons must use high-contrast --gl-ctrl-bg fill distinct from tiles');
  assert.match(glArrowRule[1], /color:\s*var\(--gl-ctrl-ink\)/, 'Gridlock arrow buttons must use --gl-ctrl-ink for high arrow contrast');
  assert.match(glArrowRule[1], /border-radius:\s*999px/, 'Gridlock arrow buttons must use rounded pill/circle geometry distinct from square tiles');
  const glNudgeRule = stylesCss.match(/\.gl-nudge-btn\s*\{([^}]*)\}/);
  assert.ok(glNudgeRule, 'Expected .gl-nudge-btn rule in styles.css');
  assert.match(glNudgeRule[1], /background:\s*var\(--gl-ctrl-bg\)/, 'Gridlock nudge buttons must use high-contrast --gl-ctrl-bg fill');

  // If any word is formed initially (or after shifting), clicking its chip highlights its tiles with .gl-word-spotlight
  const findWordBtn = () => byId.get('gridlock-stage').querySelector('.gl-word-btn');
  if (!findWordBtn()) {
    byId.get('gridlock-stage').querySelector('.gl-arrow-btn').click();
    await new Promise((r) => setTimeout(r, 30));
  }
  const wordBtn = findWordBtn();
  if (wordBtn) {
    wordBtn.click();
    assert.ok(byId.get('gridlock-stage').querySelectorAll('.gl-word-spotlight').length >= 3, 'Clicking a Gridlock word chip should spotlight its tiles');
  }

  // Now launch 10x10 Gridlock via Compete tab quick-launch -> full-width compact grid + 44px Row/Col nudge bar (no cramped 40-button perimeter!)
  byId.get('btn-back-home').click();
  document.querySelector('[data-home-tab="daily"]').click();
  document.querySelector('[data-quick-launch="GRIDLOCK_MEDIUM"]').click();
  const gl10Loaded = await waitForCondition(() =>
    !byId.get('screen-match').classList.contains('hidden') &&
    byId.get('gridlock-stage').querySelectorAll('.gl-cell').length === 100
  );
  assert.equal(gl10Loaded, true, '10x10 Gridlock should render 100 .gl-cell elements');
  assert.equal(byId.get('gridlock-stage').querySelectorAll('.gl-arrow-btn').length, 0, '10x10 Gridlock must omit cramped perimeter arrows to keep tiles legible');
  assert.equal(byId.get('gridlock-stage').querySelectorAll('.gl-nudge-btn').length, 4, '10x10 Gridlock must render 4 accessible Row/Column nudge buttons');
  assert.equal(byId.get('commentary-panel').classList.contains('hidden'), true, '10x10 Gridlock must also keep duplicate #commentary-panel hidden');
  assert.equal(byId.get('history-panel').classList.contains('hidden'), true, '10x10 Gridlock must also keep Turn Log hidden');
  const prevShifts = byId.get('topbar-bag-text').textContent;
  byId.get('gridlock-stage').querySelector('.gl-nudge-btn').click();
  await new Promise((r) => setTimeout(r, 30));
  assert.notEqual(byId.get('topbar-bag-text').textContent, prevShifts, 'Clicking Row/Col nudge button should shift the Gridlock grid');

  // Verify Daily Puzzle hides irrelevant bag, Turn Log, commentary, and scoreboard (no misleading "0 tiles left")
  byId.get('btn-back-home').click();
  document.querySelector('[data-home-tab="daily"]').click();
  document.querySelector('[data-quick-launch="DAILY_PUZZLE"]').click();
  assert.equal(
    await waitForCondition(() => !byId.get('screen-match').classList.contains('hidden') && /Daily Puzzle/i.test(byId.get('active-ruleset-pill').textContent)),
    true,
    'Daily Puzzle should launch'
  );
  assert.doesNotMatch(byId.get('topbar-bag-text').textContent, /0 tiles left/, 'Daily Puzzle must not display 0 tiles left');
  assert.equal(byId.get('btn-bag').classList.contains('hidden'), true, 'Daily Puzzle must hide irrelevant Tile Bag button');
  assert.equal(byId.get('history-panel').classList.contains('hidden'), true, 'Daily Puzzle must hide irrelevant Turn Log');
  assert.equal(byId.get('commentary-panel').classList.contains('hidden'), true, 'Daily Puzzle must hide irrelevant Table Talk');
  assert.equal(byId.get('scoreboard').classList.contains('hidden'), true, 'Daily Puzzle must hide redundant single-seat scoreboard');
  assert.doesNotMatch(byId.get('mode-hud').textContent, /^Daily \d{4}-/, 'Daily Puzzle #mode-hud must not repeat date already in header');

  // Verify Daily Board Clear hides Tile Bag & Table Talk, labels history as Peeled Words, and avoids duplicate tile counts
  byId.get('btn-back-home').click();
  document.querySelector('[data-home-tab="daily"]').click();
  document.querySelector('[data-quick-launch="DAILY_BOARD_CLEAR"]').click();
  assert.equal(
    await waitForCondition(() => !byId.get('screen-match').classList.contains('hidden') && /Board Clear/i.test(byId.get('active-ruleset-pill').textContent)),
    true,
    'Daily Board Clear should launch'
  );
  assert.match(byId.get('topbar-bag-text').textContent, /cleared.*left/i, 'Daily Board Clear topbar must show cleared % and moves left');
  assert.equal(byId.get('btn-bag').classList.contains('hidden'), true, 'Daily Board Clear must hide Tile Bag button');
  assert.equal(byId.get('commentary-panel').classList.contains('hidden'), true, 'Daily Board Clear must hide irrelevant Table Talk');
  assert.equal(byId.get('scoreboard').classList.contains('hidden'), true, 'Daily Board Clear must hide redundant single-seat scoreboard');
  assert.equal(byId.get('history-panel').classList.contains('hidden'), false, 'Daily Board Clear keeps peeled-words log');
  assert.equal(byId.get('history-heading').textContent, 'Peeled Words', 'Daily Board Clear should label log as Peeled Words');

  // Verify Rack Practice hides all irrelevant match controls (Hint, Bag, Resign, Scoreboard, Table Talk, Turn Log)
  byId.get('btn-back-home').click();
  document.querySelector('[data-home-tab="daily"]').click();
  byId.get('btn-tools-practice').click();
  assert.equal(
    await waitForCondition(() => !byId.get('screen-match').classList.contains('hidden') && !byId.get('practice-stage').classList.contains('hidden')),
    true,
    'Rack Practice should launch'
  );
  assert.equal(byId.get('btn-hint').classList.contains('hidden'), true, 'Rack Practice must hide Hint button');
  assert.equal(byId.get('btn-bag').classList.contains('hidden'), true, 'Rack Practice must hide Tile Bag button');
  assert.equal(byId.get('btn-resign').classList.contains('hidden'), true, 'Rack Practice must hide Resign menu item');
  assert.equal(byId.get('scoreboard').classList.contains('hidden'), true, 'Rack Practice must hide Scoreboard');
  assert.equal(byId.get('commentary-panel').classList.contains('hidden'), true, 'Rack Practice must hide Table Talk');
  assert.equal(byId.get('history-panel').classList.contains('hidden'), true, 'Rack Practice must hide Turn Log');

  // Switching back to a Standard match restores commentary, Turn Log, scoreboard, hint, resign, and bag button
  byId.get('btn-back-home').click();
  document.querySelector('[data-home-tab="play"]').click();
  byId.get('btn-quick-play').click();
  const stdRestored = await waitForCondition(() =>
    !byId.get('screen-match').classList.contains('hidden') &&
    !byId.get('board-grid').classList.contains('hidden')
  );
  assert.equal(stdRestored, true, 'Standard match should start after Gridlock/Daily/Practice');
  assert.equal(byId.get('scoreboard').classList.contains('hidden'), false, 'Standard match must restore Scoreboard');
  assert.equal(byId.get('commentary-panel').classList.contains('hidden'), false, 'Standard match must restore #commentary-panel');
  assert.equal(byId.get('history-panel').classList.contains('hidden'), false, 'Standard match must restore Turn Log panel');
  assert.equal(byId.get('btn-bag').classList.contains('hidden'), false, 'Standard match must restore Tile Bag button');
  assert.equal(byId.get('btn-hint').classList.contains('hidden'), false, 'Standard match must restore Hint button');
  assert.equal(byId.get('btn-resign').classList.contains('hidden'), false, 'Standard match must restore Resign menu item');
});

test('PR #3 CodeRabbit UI fixes: Shifty overrides survive Play Again without leaking to Standard, and clock expiry triggers Pass & Play handoff', async () => {
  const { byId, document, sandbox } = await bootApp('');

  // 1. Launch Shifty Mode with non-default 9x9 ring-only interval 5
  document.querySelector('[data-launch-mode="SHIFTY"]').click();
  byId.get('cfg-shifty-lines').checked = false;
  byId.get('cfg-shifty-lines').dispatchEvent({ type: 'change', target: byId.get('cfg-shifty-lines') });
  byId.get('cfg-shifty-size').value = '9';
  document.querySelector('[data-cfg-shifty-interval="5"]').click();
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });

  const shiftyStarted = await waitForCondition(() =>
    !byId.get('screen-match').classList.contains('hidden') &&
    byId.get('board-grid').children.length === 81
  );
  assert.equal(shiftyStarted, true, 'Shifty match should start with 9x9 (81 cells)');
  assert.match(byId.get('shifty-banner').textContent, /Ring.*in 5 turns/i, 'Shifty match should use ring-only interval 5');

  // Resign and click Play Again -> must retain 9x9 and ring-only interval 5!
  byId.get('btn-resign').click();
  const finished = await waitForCondition(() => !byId.get('gameover-banner').classList.contains('hidden'));
  assert.equal(finished, true);
  const rematchBtn = byId.get('gameover-banner').querySelector('button');
  assert.ok(rematchBtn, 'Expected Play Again button in gameover banner');
  rematchBtn.click();

  const replayed = await waitForCondition(() =>
    byId.get('gameover-banner').classList.contains('hidden') &&
    byId.get('board-grid').children.length === 81
  );
  assert.equal(replayed, true, 'Play Again on Shifty match must retain 9x9 board size');
  assert.match(byId.get('shifty-banner').textContent, /Ring.*in 5 turns/i, 'Play Again on Shifty match must retain ring-only interval 5');

  // Return Home and launch ordinary Standard Quick Play -> must NOT inherit 9x9 or Shifty!
  byId.get('btn-back-home').click();
  const standardCard = byId.get('home-rulesets-list').children.find((c) => /^Standard\b/.test((c.querySelector('.ruleset-card-name')?.textContent || '').trim()));
  assert.ok(standardCard, 'Expected Standard ruleset card on Home');
  standardCard.querySelector('.ruleset-card-main').click();
  byId.get('btn-quick-play').click();
  const standardLoaded = await waitForCondition(() =>
    !byId.get('screen-match').classList.contains('hidden') &&
    byId.get('board-grid').children.length === 225
  );
  assert.equal(standardLoaded, true, 'Standard Quick Play after Shifty must launch 15x15 without Shifty overrides');
  assert.equal(byId.get('shifty-banner').classList.contains('hidden'), true, 'Standard Quick Play must not inherit Shifty');

  // 2. Verify clock-expiry branch invokes Pass & Play handoff curtain when play continues
  assert.match(
    appJsSource,
    /if \(standardTurnOrStatusChanged\)[\s\S]{0,600}maybePromptHandoff\(prevState\?\.activeSeatIndex\)/,
    'Timed expiry in Standard/Daily Match must invoke maybePromptHandoff when play continues'
  );

  // 3. Verify decay-danger uses ::after so it never collides with [data-bonus-patterns="true"] ::before
  assert.match(stylesCss, /\.cell\.decay-danger:not\(\.bonus-BLOCKED\)::after/, 'decay-danger must use ::after to avoid bonus-pattern ::before collision');
  assert.doesNotMatch(stylesCss, /\.cell\.decay-danger:not\(\.bonus-BLOCKED\)::before/, 'decay-danger must not use ::before');

  // 4. Verify Gridlock preserves keyboard focus across Shift+Arrow and nudge button activations
  byId.get('btn-back-home').click();
  document.querySelector('[data-home-tab="daily"]').click();
  document.querySelector('[data-quick-launch="GRIDLOCK_MEDIUM"]').click();
  const gl10Ready = await waitForCondition(() =>
    !byId.get('screen-match').classList.contains('hidden') &&
    byId.get('gridlock-stage').querySelectorAll('.gl-cell').length === 100
  );
  assert.equal(gl10Ready, true);

  const stage = byId.get('gridlock-stage');
  const startCell = stage.querySelectorAll('.gl-cell').find((c) => c.dataset.x === '5' && c.dataset.y === '5');
  assert.ok(startCell, 'Expected center cell (5,5) on 10x10 Gridlock');
  startCell.focus();
  assert.equal(document.activeElement, startCell);

  // Shift+ArrowRight moves (5,5) -> (6,5) and rebuilds gridlock-stage; focus must follow to rebuilt (6,5) cell
  sandbox.dispatchEvent({ type: 'keydown', key: 'ArrowRight', shiftKey: true, target: startCell, preventDefault() {} });
  await new Promise((r) => setTimeout(r, 30));
  assert.notEqual(document.activeElement, startCell, 'Rebuilt gridlock-stage replaces the old cell node');
  assert.equal(document.activeElement?.classList?.contains('gl-cell'), true, 'Shift+ArrowRight must restore focus to a .gl-cell');
  assert.equal(document.activeElement?.dataset?.x, '6', 'Shift+ArrowRight must move focus to column 6');
  assert.equal(document.activeElement?.dataset?.y, '5', 'Shift+ArrowRight must keep focus on row 5');

  const nudgeBtn = stage.querySelector('.gl-nudge-btn');
  assert.ok(nudgeBtn, 'Expected nudge button on 10x10 Gridlock');
  const expectedNudgeKey = nudgeBtn.dataset.nudgeKey;
  nudgeBtn.focus();
  nudgeBtn.click();
  await new Promise((r) => setTimeout(r, 30));
  assert.equal(
    document.activeElement?.dataset?.nudgeKey,
    expectedNudgeKey,
    'Activating a Gridlock nudge button must restore keyboard focus to the rebuilt nudge button'
  );
});

test('Deep WASM UI coverage: Growing aiCount isolation, Accessibility presets & System light theme, Challenge HUD, MP in-dev collapse reset, fullRackBonus 0, and custom Theme Name', async () => {
  const { byId, document, sandbox, localStorage } = await bootApp('');

  // 1. Growing Competitive aiCount survives Play Again and does NOT leak to Pass & Play Standard
  document.querySelector('[data-launch-mode="GROWING_SOLO"]').click();
  const compCard = byId.get('mode-cards-grid').children.find((c) => /Competitive/i.test(c.textContent));
  assert.ok(compCard);
  compCard.click();
  byId.get('cfg-players').value = '3';
  byId.get('cfg-players').dispatchEvent({ type: 'change', target: byId.get('cfg-players') });
  byId.get('cfg-growing-ai-count').value = '1';
  byId.get('cfg-growing-ai-count').dispatchEvent({ type: 'change', target: byId.get('cfg-growing-ai-count') });
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  assert.equal(
    await waitForCondition(() => !byId.get('screen-match').classList.contains('hidden') && byId.get('scoreboard').children.length === 3),
    true
  );
  // Resign -> Play Again preserves 3 seats with 1 AI
  byId.get('btn-resign').click();
  assert.equal(await waitForCondition(() => !byId.get('gameover-banner').classList.contains('hidden')), true);
  byId.get('gameover-banner').querySelector('button').click();
  assert.equal(
    await waitForCondition(() => byId.get('gameover-banner').classList.contains('hidden') && byId.get('scoreboard').children.length === 3),
    true,
    'Play Again on Growing Competitive must retain 3 seats'
  );
  assert.equal(
    byId.get('scoreboard').children.filter((c) => /AI/i.test(c.textContent)).length,
    1,
    'Play Again on Growing Competitive must retain 1 AI bot'
  );
  // Return Home and start 3P Pass & Play Standard -> must have 0 AI seats
  byId.get('btn-back-home').click();
  byId.get('btn-quick-customize').click();
  byId.get('cfg-mode').value = 'PASS_AND_PLAY';
  byId.get('cfg-mode').dispatchEvent({ type: 'change', target: byId.get('cfg-mode') });
  byId.get('cfg-players').value = '3';
  byId.get('cfg-players').dispatchEvent({ type: 'change', target: byId.get('cfg-players') });
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  assert.equal(
    await waitForCondition(() => !byId.get('screen-match').classList.contains('hidden') && byId.get('scoreboard').children.length === 3),
    true
  );
  assert.equal(
    byId.get('scoreboard').children.filter((c) => /AI/i.test(c.textContent)).length,
    0,
    'Growing Competitive aiCount must never leak into Pass & Play Standard'
  );
  byId.get('btn-back-home').click();

  // 2. Display & Accessibility: all 5 presets, Easy-Read OFF reset, Reset Defaults, and System theme matching light
  byId.get('btn-home-display').click();
  const rootDs = document.documentElement.dataset;
  const activeScaleVal = () => Number(
    document.querySelectorAll('[data-display-scale]').find((b) => b.classList.contains('active'))?.dataset?.displayScale || 1
  );
  const presetExpectations = [
    ['LOW_VISION', () => rootDs.highContrast === 'true' && rootDs.bonusPatterns === 'true' && byId.get('display-reading-font').value === 'HYPERLEGIBLE' && activeScaleVal() >= 1.4],
    ['SCREEN_READER', () => rootDs.reduceMotion === 'true' && rootDs.bonusPatterns === 'true' && byId.get('display-show-coords').checked === true],
    ['MOTOR_ONE_HANDED', () => rootDs.reduceMotion === 'true' && activeScaleVal() >= 1.25],
    ['DEAF_HOH', () => rootDs.bonusPatterns === 'true' && byId.get('display-show-coords').checked === true],
    ['FOCUS_CALM', () => rootDs.reduceMotion === 'true' && byId.get('display-reading-font').value === 'HYPERLEGIBLE' && rootDs.bonusPatterns === 'false']
  ];
  for (const [presetId, check] of presetExpectations) {
    const btn = document.querySelector(`[data-display-preset="${presetId}"]`);
    assert.ok(btn, `Missing Accessibility Preset button ${presetId}`);
    btn.click();
    assert.equal(check(), true, `Accessibility Preset ${presetId} did not apply expected DOM attributes`);
  }
  // Easy-Read ON then OFF resets Easy-Read preferences
  byId.get('display-easy-read').checked = true;
  byId.get('display-easy-read').dispatchEvent({ type: 'change', target: byId.get('display-easy-read') });
  assert.equal(rootDs.highContrast, 'true');
  byId.get('display-easy-read').checked = false;
  byId.get('display-easy-read').dispatchEvent({ type: 'change', target: byId.get('display-easy-read') });
  assert.equal(rootDs.highContrast, 'false');
  assert.equal(rootDs.bonusPatterns, 'false');
  assert.equal(rootDs.reduceMotion, 'false');

  // Reset Defaults button clears preferences and unchecks Easy-Read
  byId.get('display-easy-read').checked = true;
  byId.get('display-easy-read').dispatchEvent({ type: 'change', target: byId.get('display-easy-read') });
  byId.get('btn-display-reset').click();
  assert.equal(byId.get('display-easy-read').checked, false, 'Reset Defaults must uncheck Easy-Read');
  assert.equal(rootDs.highContrast, 'false');

  // System theme resolves dataset.theme="light" when matchMedia prefers-color-scheme: light matches
  sandbox.window.matchMedia = (q) => ({ matches: /prefers-color-scheme:\s*light/i.test(q), addEventListener() {}, removeEventListener() {} });
  const sysThemeBtn = byId.get('display-theme-system');
  assert.ok(sysThemeBtn, 'Expected System theme button');
  sysThemeBtn.click();
  assert.equal(localStorage.getItem('cw-theme'), 'system');
  assert.equal(rootDs.theme, 'light', 'System theme must follow prefers-color-scheme: light');
  byId.get('modal-display').classList.add('hidden');

  // 3. Ruleset Editor JSON import/save preserves fullRackBonus: 0 AND Challenge + Clock HUD works live
  byId.get('btn-home-new-rules').click();
  byId.get('btn-re-import-json').click();
  byId.get('re-io-text').value = JSON.stringify({
    name: 'Zero Bingo Challenge',
    width: 7,
    height: 7,
    fullRackBonus: 0,
    challengePolicy: 'DOUBLE_CHALLENGE',
    clockMode: 'PER_TURN',
    perTurnSeconds: 60,
    customTileDistribution: [
      { symbol: 'Q', count: 15, points: 10, isBlank: false },
      { symbol: 'Z', count: 15, points: 10, isBlank: false }
    ]
  });
  byId.get('btn-re-io-apply').click();
  assert.match(byId.get('re-acc-bag-title').textContent, /Full-Rack Bonus:\s*\+0/, 'Importing fullRackBonus:0 must display +0');
  byId.get('ruleset-editor-form').dispatchEvent({ type: 'submit', preventDefault() {} });

  const savedCustomList = JSON.parse(localStorage.getItem('cw-custom-rulesets') || '[]');
  const savedZero = savedCustomList.find((r) => r.name === 'Zero Bingo Challenge');
  assert.ok(savedZero, 'Expected saved Zero Bingo Challenge ruleset in localStorage');
  assert.equal(savedZero.fullRackBonus, 0, 'Saved ruleset must preserve fullRackBonus === 0 instead of defaulting to 50');
  assert.equal(savedZero.challengePolicy, 'DOUBLE_CHALLENGE');

  // Launch saved custom ruleset in 2P Pass & Play -> play bluff -> verify Clock & Challenge HUD + retract via #btn-mode-extra
  byId.get('btn-quick-customize').click();
  byId.get('cfg-mode').value = 'PASS_AND_PLAY';
  byId.get('cfg-mode').dispatchEvent({ type: 'change', target: byId.get('cfg-mode') });
  byId.get('cfg-players').value = '2';
  byId.get('cfg-players').dispatchEvent({ type: 'change', target: byId.get('cfg-players') });
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  assert.equal(
    await waitForCondition(() => !byId.get('screen-match').classList.contains('hidden') && byId.get('board-grid').children.length === 49),
    true
  );
  assert.match(byId.get('mode-hud').textContent, /Turn Clock/i, 'Per-turn clock ruleset must render Turn Clock chip in #mode-hud');

  // Place two tiles on center (3,3) and (4,3) and submit provisional play
  const rackTiles = byId.get('rack-row').children;
  assert.ok(rackTiles.length >= 2);
  rackTiles[0].click();
  byId.get('board-grid').children[3 * 7 + 3].click();
  byId.get('rack-row').children[1].click();
  byId.get('board-grid').children[3 * 7 + 4].click();
  byId.get('btn-play').click();
  assert.equal(
    await waitForCondition(() => !byId.get('modal-handoff').classList.contains('hidden') || /Challengeable:/i.test(byId.get('mode-hud').textContent)),
    true
  );
  if (!byId.get('modal-handoff').classList.contains('hidden')) {
    byId.get('btn-handoff-reveal').click();
  }
  assert.equal(
    await waitForCondition(() =>
      /Challengeable:/i.test(byId.get('mode-hud').textContent) &&
      !byId.get('btn-mode-extra').classList.contains('hidden') &&
      /Challenge Play/i.test(byId.get('btn-mode-extra').textContent)
    ),
    true,
    'Opponent seat should see Challengeable chip in #mode-hud and Challenge Play button'
  );
  byId.get('btn-mode-extra').click();
  assert.equal(
    await waitForCondition(() => byId.get('btn-mode-extra').classList.contains('hidden')),
    true,
    'Clicking Challenge Play on an invalid bluff must retract the play and clear pendingChallenge'
  );
  byId.get('btn-back-home').click();

  // 4. Multiplayer Host In-Development toggle collapse resets selected in-dev mode back to STANDARD
  byId.get('btn-home-play-friends').click();
  const mpHostToggle = byId.get('btn-mp-host-in-dev-toggle');
  assert.equal(mpHostToggle.getAttribute('aria-expanded'), 'false');
  mpHostToggle.click();
  assert.equal(mpHostToggle.getAttribute('aria-expanded'), 'true');
  const mpHostMode = byId.get('mp-host-mode');
  assert.equal(mpHostMode.children.some((o) => o.value === 'TERRITORY'), true, 'Expanding MP in-dev toggle must expose TERRITORY');
  mpHostMode.value = 'TERRITORY';
  mpHostMode.dispatchEvent({ type: 'change', target: mpHostMode });
  // Collapsing toggle must reset selected in-dev mode back to STANDARD
  mpHostToggle.click();
  assert.equal(mpHostToggle.getAttribute('aria-expanded'), 'false');
  assert.equal(mpHostMode.value, 'STANDARD', 'Collapsing MP in-dev toggle must fall back from TERRITORY to STANDARD');
  byId.get('modal-multiplayer').classList.add('hidden');

  // 5. Theme Mode with custom Theme Name + 15+ words reflects custom name in match header
  document.querySelector('[data-launch-mode="THEME_MODE"]').click();
  byId.get('cfg-theme-category').value = 'CUSTOM';
  byId.get('cfg-theme-category').dispatchEvent({ type: 'change', target: byId.get('cfg-theme-category') });
  byId.get('cfg-custom-theme-name').value = 'Space Club';
  byId.get('cfg-custom-theme-words').value = [
    'STAR', 'MOON', 'MARS', 'ORBIT', 'COMET',
    'SOLAR', 'LUNAR', 'VENUS', 'PLUTO', 'QUASAR',
    'PULSAR', 'GALAXY', 'NEBULA', 'ROCKET', 'COSMOS'
  ].join('\n');
  byId.get('cfg-custom-theme-words').dispatchEvent({ type: 'input', target: byId.get('cfg-custom-theme-words') });
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  assert.equal(
    await waitForCondition(() =>
      !byId.get('screen-match').classList.contains('hidden') &&
      /Space Club/i.test(byId.get('active-ruleset-pill').textContent)
    ),
    true,
    'Custom Theme Mode should display custom theme name Space Club in active match header'
  );
  byId.get('btn-back-home').click();
});

test('Deep Accessibility Audit regressions: landmarks, live regions, labels, 44px touch targets, reduced-motion media query, modal focus trap & inert, keyboard resume, tablist & aria-pressed sync', async () => {
  // 1. Static HTML landmark, skip-link, live-region, tablist, and label assertions
  assert.match(indexHtml, /id="skip-to-main"[^>]*class="skip-link"/, 'Expected #skip-to-main skip link');
  assert.match(indexHtml, /id="a11y-announcer"[^>]*role="status"[^>]*aria-live="polite"/, 'Expected #a11y-announcer polite live region');
  assert.match(indexHtml, /<main id="home-main-content"[^>]*tabindex="-1"/, 'Home <main> landmark must have id and tabindex=-1');
  assert.match(indexHtml, /<main id="match-main-content"[^>]*tabindex="-1"/, 'Match <main> landmark must have id and tabindex=-1');
  assert.match(indexHtml, /id="home-nav-rail"[^>]*aria-label="Primary navigation sidebar"/, 'Nav rail must have distinct aria-label');
  assert.match(indexHtml, /id="home-bottom-nav"[^>]*aria-label="Primary navigation bar"/, 'Bottom nav must have distinct aria-label');
  for (const liveId of ['reaction-toast', 'shifty-banner', 'gameover-banner']) {
    assert.match(indexHtml, new RegExp(`id="${liveId}"[^>]*aria-live="polite"`), `#${liveId} must declare aria-live="polite"`);
  }
  assert.match(indexHtml, /id="mp-error-box"[^>]*role="alert"[^>]*aria-live="assertive"/, '#mp-error-box must be an assertive alert');
  assert.match(indexHtml, /id="lookup-result"[^>]*role="status"[^>]*aria-live="polite"/, '#lookup-result must be a polite status live region');
  assert.match(indexHtml, /id="re-io-status"[^>]*role="status"[^>]*aria-live="polite"/, '#re-io-status must be a polite status live region');
  for (const inputId of ['mp-chat-input', 'lookup-input', 're-io-text']) {
    assert.match(indexHtml, new RegExp(`id="${inputId}"[^>]*aria-label="[^"]+"`), `#${inputId} must have an accessible aria-label`);
  }
  const brushMatches = indexHtml.match(/class="[^"]*re-brush-btn[^"]*"[^>]*aria-label="[^"]+"/g) || [];
  assert.equal(brushMatches.length, 7, 'All 7 Ruleset Editor board brushes must have descriptive aria-label');
  assert.match(indexHtml, /id="bag-tab-tiles"[^>]*aria-selected="true"[^>]*aria-controls="bag-pane-tiles"/);
  assert.match(indexHtml, /id="bag-tab-history"[^>]*aria-selected="false"[^>]*aria-controls="bag-pane-history"/);
  assert.match(indexHtml, /id="bag-pane-tiles"[^>]*role="tabpanel"[^>]*aria-labelledby="bag-tab-tiles"/);
  assert.match(indexHtml, /id="bag-pane-history"[^>]*role="tabpanel"[^>]*aria-labelledby="bag-tab-history"/);

  // 2. Static CSS reduced-motion media query, sr-only/skip-link, and >=44px touch targets
  assert.match(stylesCss, /@media\s*\(prefers-reduced-motion:\s*reduce\)/, 'styles.css must honor OS prefers-reduced-motion');
  assert.match(stylesCss, /\.sr-only\s*\{/, 'styles.css must define .sr-only utility');
  assert.match(stylesCss, /\.skip-link:focus-visible\s*\{/, 'styles.css must reveal .skip-link on focus-visible');
  for (const sel of [
    '\\.btn-chip', '\\.btn-sm', '\\.gl-arrow-btn', '\\.gl-word-btn',
    '\\.mode-tab', '\\.m3-seg-btn', '\\.ruleset-icon-btn', '\\.ladder-lvl-btn',
    '\\.re-brush-btn', '\\.re-step-btn', '\\.re-chip', '\\.checkbox-row'
  ]) {
    const blockMatch = stylesCss.match(new RegExp(`${sel}[^{]*\\{[^}]*min-height:\\s*(\\d+)px`));
    assert.ok(blockMatch && Number(blockMatch[1]) >= 44, `${sel} must enforce min-height >= 44px`);
  }

  // 3. Runtime reduced-motion OS default when no preference is stored
  {
    const dom = buildDomFromIndexHtml('');
    dom.sandbox.window.matchMedia = (q) => ({
      matches: /prefers-reduced-motion:\s*reduce/i.test(q),
      addEventListener() {},
      removeEventListener() {}
    });
    vm.runInNewContext(appJsSource, dom.sandbox, { filename: 'app.js' });
    const booted = await waitForCondition(() => !dom.byId.get('screen-home').classList.contains('hidden'));
    assert.equal(booted, true);
    assert.equal(
      dom.document.documentElement.dataset.reduceMotion,
      'true',
      'First-run display prefs must honor prefers-reduced-motion: reduce'
    );
  }

  // 4. Runtime modal focus management, inert background, Tab trapping, Escape close & focus restoration
  const { byId, document, sandbox } = await bootApp('');
  const triggerBtn = byId.get('btn-home-display');
  const displayModal = byId.get('modal-display');
  // Nest two focusable controls inside displayModal so getModalFocusableElements exercises real trap behavior
  const firstModalBtn = document.createElement('button');
  firstModalBtn.id = 'test-modal-first';
  const lastModalBtn = document.createElement('button');
  lastModalBtn.id = 'test-modal-last';
  displayModal.appendChild(firstModalBtn);
  displayModal.appendChild(lastModalBtn);

  triggerBtn.focus();
  assert.equal(document.activeElement, triggerBtn);
  triggerBtn.click();
  assert.equal(displayModal.classList.contains('hidden'), false, 'Display modal should open');
  assert.equal(byId.get('screen-home').inert, true, 'Background #screen-home must be inert while modal is open');
  assert.equal(byId.get('screen-home').getAttribute('aria-hidden'), 'true', 'Background #screen-home must set aria-hidden=true');
  assert.equal(document.activeElement, firstModalBtn, 'Opening modal must focus first focusable element inside modal');

  // Shift+Tab from first element wraps to last element
  let tabPrevented = false;
  sandbox.dispatchEvent({ type: 'keydown', key: 'Tab', shiftKey: true, target: firstModalBtn, preventDefault() { tabPrevented = true; } });
  assert.equal(tabPrevented, true, 'Shift+Tab on first modal focusable must preventDefault');
  assert.equal(document.activeElement, lastModalBtn, 'Shift+Tab on first focusable must wrap focus to last');

  // Tab from last element wraps back to first element
  tabPrevented = false;
  sandbox.dispatchEvent({ type: 'keydown', key: 'Tab', shiftKey: false, target: lastModalBtn, preventDefault() { tabPrevented = true; } });
  assert.equal(tabPrevented, true, 'Tab on last modal focusable must preventDefault');
  assert.equal(document.activeElement, firstModalBtn, 'Tab on last focusable must wrap focus to first');

  // Display aria-pressed sync on theme & scale controls
  byId.get('display-theme-light').click();
  assert.equal(byId.get('display-theme-light').getAttribute('aria-pressed'), 'true');
  assert.equal(byId.get('display-theme-dark').getAttribute('aria-pressed'), 'false');

  // Escape closes modal, clears inert/aria-hidden, and restores focus to triggerBtn
  sandbox.dispatchEvent({ type: 'keydown', key: 'Escape', target: firstModalBtn, preventDefault() {} });
  assert.equal(displayModal.classList.contains('hidden'), true, 'Escape must close dismissible modal');
  assert.equal(byId.get('screen-home').inert, false, 'Closing modal must clear inert on #screen-home');
  assert.equal(byId.get('screen-home').getAttribute('aria-hidden'), null, 'Closing modal must remove aria-hidden on #screen-home');
  assert.equal(document.activeElement, triggerBtn, 'Closing modal must restore focus to triggering control');

  // 5. New game sheet (#modal-new-game) sets inert, focuses #btn-quick-play, syncs AI aria-pressed, and restores focus on Escape
  const newGameBtn = byId.get('btn-home-new-game');
  newGameBtn.focus();
  newGameBtn.click();
  assert.equal(byId.get('modal-new-game').classList.contains('hidden'), false, 'New game sheet should open');
  assert.equal(byId.get('screen-home').inert, true, 'Background #screen-home must be inert while #modal-new-game is open');
  assert.equal(document.activeElement, byId.get('btn-quick-play'), 'Opening #modal-new-game must focus #btn-quick-play');

  const hardBand = document.querySelector('[data-ai-band="HARD"]');
  const easyBand = document.querySelector('[data-ai-band="EASY"]');
  assert.ok(hardBand && easyBand);
  hardBand.click();
  assert.equal(hardBand.getAttribute('aria-pressed'), 'true');
  assert.equal(easyBand.getAttribute('aria-pressed'), 'false');

  sandbox.dispatchEvent({ type: 'keydown', key: 'Escape', target: hardBand, preventDefault() {} });
  assert.equal(byId.get('modal-new-game').classList.contains('hidden'), true, 'Escape must close #modal-new-game');
  assert.equal(byId.get('screen-home').inert, false, 'Closing #modal-new-game must clear inert on #screen-home');
  assert.equal(document.activeElement, newGameBtn, 'Closing #modal-new-game must restore focus to #btn-home-new-game');

  // 6. Start a match via New game sheet, go Home, verify Enter key on #home-resume-card resumes match & updates #skip-to-main href
  newGameBtn.click();
  byId.get('btn-quick-play').click();
  assert.equal(
    await waitForCondition(() => !byId.get('screen-match').classList.contains('hidden') && byId.get('board-grid').children.length === 225),
    true
  );
  assert.equal(byId.get('skip-to-main').getAttribute('href'), '#match-main-content');

  // Bag modal tabs sync aria-selected
  byId.get('btn-bag').click();
  byId.get('bag-tab-history').click();
  assert.equal(byId.get('bag-tab-history').getAttribute('aria-selected'), 'true');
  assert.equal(byId.get('bag-tab-tiles').getAttribute('aria-selected'), 'false');
  byId.get('bag-tab-tiles').click();
  assert.equal(byId.get('bag-tab-tiles').getAttribute('aria-selected'), 'true');
  assert.equal(byId.get('bag-tab-history').getAttribute('aria-selected'), 'false');
  sandbox.dispatchEvent({ type: 'keydown', key: 'Escape', target: byId.get('bag-tab-tiles'), preventDefault() {} });

  byId.get('btn-back-home').click();
  assert.equal(byId.get('skip-to-main').getAttribute('href'), '#home-main-content');
  assert.equal(byId.get('home-resume-section').classList.contains('hidden'), false);
  let resumePrevented = false;
  byId.get('home-resume-card').dispatchEvent({
    type: 'keydown',
    key: 'Enter',
    target: byId.get('home-resume-card'),
    preventDefault() { resumePrevented = true; }
  });
  assert.equal(resumePrevented, true, 'Enter on #home-resume-card must preventDefault');
  assert.equal(byId.get('screen-match').classList.contains('hidden'), false, 'Enter on #home-resume-card must resume match');
});

test('Regression guards: bottom nav centering/locked app-shell/single-tap, Gridlock 3 sizes, Custom Boards reachability, Mixed Human+AI setup, and Multiplayer Shifty without FFA_GROWING', async () => {
  // 1. Bottom nav CSS & DOM anti-regression (centered 3-column in-flow flex bar inside locked mobile viewport shell; never position:fixed/sticky over root scroll)
  const bottomNavBlock = stylesCss.match(/\.m3-bottom-nav\s*\{([^}]*)\}/);
  assert.ok(bottomNavBlock, 'Expected .m3-bottom-nav rule in styles.css');
  assert.match(bottomNavBlock[1], /grid-template-columns:\s*repeat\(3,\s*minmax\(0,\s*1fr\)\)/, 'Bottom nav must have 3 equal columns matching Play, Daily, You');
  assert.doesNotMatch(bottomNavBlock[1], /repeat\(4,/, 'Bottom nav must not have stale 4-column grid that pushes tabs off-center');
  assert.match(bottomNavBlock[1], /position:\s*static/, 'Bottom nav must be an in-flow flex item (position: static) inside the locked viewport shell so mobile dynamic toolbars cannot detach it');
  assert.doesNotMatch(bottomNavBlock[1], /position:\s*(fixed|sticky)/, 'Bottom nav must not use position: fixed/sticky over document scroll');
  assert.match(bottomNavBlock[1], /flex-shrink:\s*0/, 'Bottom nav must set flex-shrink: 0 so scrolling content cannot compress or shift it');
  assert.match(bottomNavBlock[1], /touch-action:\s*manipulation/, 'Bottom nav must set touch-action: manipulation for single-tap response');
  assert.match(bottomNavBlock[1], /overscroll-behavior:\s*none/, 'Bottom nav must block overscroll chaining');
  assert.match(
    stylesCss,
    /@media\s*\(hover:\s*hover\)\s*and\s*\(pointer:\s*fine\)\s*\{\s*\.m3-nav-item:hover\s+\.m3-nav-pill/,
    'Bottom nav :hover pill highlight must be scoped to fine-pointer hover devices to prevent two-tap selection on touchscreens'
  );
  const mobileMediaMatch = stylesCss.match(/@media\s*\(max-width:\s*840px\)\s*\{([\s\S]*?)\n\}/);
  assert.ok(mobileMediaMatch, 'Expected @media (max-width: 840px) block in styles.css');
  assert.match(
    mobileMediaMatch[1],
    /\.home-screen\s*\{[^}]*position:\s*fixed;[^}]*inset:\s*0;[^}]*overflow:\s*hidden;/,
    'Mobile .home-screen must lock to a fixed full-viewport flex shell so root document scroll never triggers browser toolbar jitter'
  );
  assert.match(
    mobileMediaMatch[1],
    /\.home-main\s*\{[^}]*overflow-y:\s*auto;[^}]*overscroll-behavior:\s*contain;/,
    'Mobile .home-main must be the isolated internal scroll container above the bottom nav'
  );
  const btnBlock = stylesCss.match(/^\.btn\s*\{([^}]*)\}/m);
  assert.ok(btnBlock, 'Expected .btn rule in styles.css');
  assert.match(btnBlock[1], /user-select:\s*none/, 'Buttons must disable text selection on mobile hold');
  assert.match(btnBlock[1], /touch-action:\s*manipulation/, 'Buttons must set touch-action: manipulation');
  assert.match(
    stylesCss,
    /#modal-ruleset-editor\s*\{[^}]*z-index:\s*65/,
    'Ruleset & Custom Board Studio must stack above Match Setup and Multiplayer modals'
  );

  const { byId, document, sandbox } = await bootApp('');
  assert.equal(document.documentElement.classList.contains('home-viewport-locked'), true, 'Home screen must lock root viewport class on boot');
  assert.equal(document.body.classList.contains('home-viewport-locked'), true, 'Home screen must lock body viewport class on boot');

  // Verify exact 3 bottom nav buttons in index.html, single-click switching, and internal scroll reset
  const bottomNavHtmlMatch = indexHtml.match(/<nav[^>]*id="home-bottom-nav"[^>]*>([\s\S]*?)<\/nav>/);
  assert.ok(bottomNavHtmlMatch, 'Expected <nav id="home-bottom-nav"> in index.html');
  const bottomNavTabsInHtml = Array.from(bottomNavHtmlMatch[1].matchAll(/data-home-tab="([^"]+)"/g), (m) => m[1]);
  assert.deepEqual(bottomNavTabsInHtml, ['play', 'daily', 'you'], 'Bottom nav must have exactly 3 tabs (Play, Daily, You)');
  for (const tabId of ['daily', 'you', 'play']) {
    const btns = document.querySelectorAll(`[data-home-tab="${tabId}"]`);
    assert.ok(btns.length >= 1, `Missing nav button for ${tabId}`);
    const btn = btns[btns.length - 1];
    byId.get('home-main-content').scrollTop = 240;
    btn.click();
    assert.equal(byId.get(`home-tab-${tabId}`).classList.contains('hidden'), false, `Single click must immediately reveal ${tabId} tab`);
    assert.equal(btn.getAttribute('aria-current'), 'page', `Active nav tab ${tabId} must set aria-current="page"`);
    assert.equal(byId.get('home-main-content').scrollTop, 0, `Switching to ${tabId} tab must reset internal .home-main scrollTop to 0`);
  }

  // 2. Gridlock offers all 3 sizes (5x5, 10x10, 15x15) on Daily tab AND switchable live in-game
  document.querySelector('[data-home-tab="daily"]').click();
  for (const glId of ['GRIDLOCK_SMALL', 'GRIDLOCK_MEDIUM', 'GRIDLOCK_LARGE']) {
    assert.ok(
      document.querySelector(`[data-quick-launch="${glId}"]`),
      `Daily tab must offer quick launch for ${glId}`
    );
  }
  document.querySelector('[data-quick-launch="GRIDLOCK_MEDIUM"]').click();
  assert.equal(
    await waitForCondition(() => byId.get('gridlock-stage').querySelectorAll('.gl-cell').length === 100),
    true,
    'GRIDLOCK_MEDIUM should launch 10x10 board'
  );
  assert.equal(document.documentElement.classList.contains('home-viewport-locked'), false, 'Match screen must release home-viewport-locked so match scrolling works normally');
  const glSizeBar = byId.get('gridlock-stage').querySelector('.gl-size-bar');
  assert.ok(glSizeBar, 'In-game Gridlock stage must render #gridlock-size-selector');
  assert.equal(glSizeBar.id, 'gridlock-size-selector');
  const glSizeChips = glSizeBar.querySelectorAll('.gl-size-chip');
  assert.equal(glSizeChips.length, 3, 'In-game Gridlock selector must offer Small, Medium, and Large');
  glSizeChips.find((b) => b.dataset.gridlockSize === 'GRIDLOCK_SMALL').click();
  assert.equal(
    await waitForCondition(() => byId.get('gridlock-stage').querySelectorAll('.gl-cell').length === 25),
    true,
    'Switching Gridlock in-game to Small must rebuild a 5x5 (25-cell) grid'
  );
  byId.get('gridlock-stage').querySelectorAll('.gl-size-chip').find((b) => b.dataset.gridlockSize === 'GRIDLOCK_LARGE').click();
  assert.equal(
    await waitForCondition(() => byId.get('gridlock-stage').querySelectorAll('.gl-cell').length === 225),
    true,
    'Switching Gridlock in-game to Large must rebuild a 15x15 (225-cell) grid'
  );
  byId.get('btn-back-home').click();
  assert.equal(document.documentElement.classList.contains('home-viewport-locked'), true, 'Returning to Home screen must re-lock home-viewport-locked');

  // 3. Custom Boards & Rulesets Studio reachable from New Game sheet, Match Setup, Multiplayer, and You tab (open by default)
  assert.notEqual(byId.get('home-rulesets-section').getAttribute('open'), null, 'Game Rules section on You tab must start expanded');

  // From New Game sheet
  byId.get('btn-home-new-game').click();
  byId.get('btn-new-game-custom-rules').click();
  assert.equal(byId.get('modal-ruleset-editor').classList.contains('hidden'), false, '+ Custom Board from New Game sheet must open Ruleset Studio');
  sandbox.dispatchEvent({ type: 'keydown', key: 'Escape', target: byId.get('re-name'), preventDefault() {} });
  assert.equal(byId.get('modal-ruleset-editor').classList.contains('hidden'), true);

  // From Match Setup -> create & save a 9x9 custom board -> auto-selected in cfg-preset & mp-host-preset
  byId.get('btn-home-new-game').click();
  byId.get('btn-quick-customize').click();
  byId.get('btn-setup-new-rules').click();
  assert.equal(byId.get('modal-ruleset-editor').classList.contains('hidden'), false, '+ New Custom Board / Rules from Match Setup must open Ruleset Studio');
  byId.get('re-name').value = 'Pocket 9x9 Custom';
  byId.get('re-width').value = '9';
  byId.get('re-width').dispatchEvent({ type: 'change', target: byId.get('re-width') });
  byId.get('re-height').value = '9';
  byId.get('re-height').dispatchEvent({ type: 'change', target: byId.get('re-height') });
  byId.get('ruleset-editor-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  assert.equal(byId.get('modal-ruleset-editor').classList.contains('hidden'), true, 'Saving custom board should close Ruleset Studio');
  assert.equal(byId.get('modal-new-match').classList.contains('hidden'), false, 'Match Setup should remain open with newly saved custom board selected');
  const savedPresetId = byId.get('cfg-preset').value;
  assert.match(savedPresetId, /^custom-/, 'Newly created custom board must be auto-selected in #cfg-preset');
  assert.equal(byId.get('mp-host-preset').value, savedPresetId, 'Newly created custom board must also be synced into #mp-host-preset');
  byId.get('btn-setup-edit-rules').click();
  assert.equal(byId.get('modal-ruleset-editor').classList.contains('hidden'), false, 'Customize Selected must reopen Ruleset Studio for the selected ruleset');
  assert.equal(byId.get('re-name').value, 'Pocket 9x9 Custom');
  byId.get('btn-re-save-play').click();
  assert.equal(
    await waitForCondition(() => !byId.get('screen-match').classList.contains('hidden') && byId.get('board-grid').children.length === 81),
    true,
    'Save & Play Now from Ruleset Studio must launch the custom 9x9 (81-cell) board'
  );
  byId.get('btn-back-home').click();

  // From Multiplayer modal
  byId.get('btn-home-play-friends').click();
  byId.get('btn-mp-new-rules').click();
  assert.equal(byId.get('modal-ruleset-editor').classList.contains('hidden'), false, '+ Custom Board / Rules from Multiplayer must open Ruleset Studio');
  sandbox.dispatchEvent({ type: 'keydown', key: 'Escape', target: byId.get('re-name'), preventDefault() {} });
  sandbox.dispatchEvent({ type: 'keydown', key: 'Escape', target: byId.get('mp-display-name'), preventDefault() {} });

  // 4. Mixed AI + Human players in Wasm game setups (Standard & Item Mode)
  byId.get('btn-home-new-game').click();
  byId.get('btn-quick-customize').click();
  byId.get('cfg-preset').value = 'STANDARD';
  byId.get('cfg-preset').dispatchEvent({ type: 'change', target: byId.get('cfg-preset') });
  byId.get('cfg-players').value = '3';
  byId.get('cfg-players').dispatchEvent({ type: 'change', target: byId.get('cfg-players') });
  byId.get('cfg-mode').value = 'MIXED';
  byId.get('cfg-mode').dispatchEvent({ type: 'change', target: byId.get('cfg-mode') });
  assert.equal(byId.get('cfg-seat-roster-section').classList.contains('hidden'), false, 'Seat Roster must be visible for 3-player Standard setup');
  assert.match(byId.get('cfg-seat-roster-summary').textContent, /2 Humans.*1 AI/, '3-player MIXED should default to 2 Humans + 1 AI');
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  assert.equal(
    await waitForCondition(() => !byId.get('screen-match').classList.contains('hidden') && byId.get('scoreboard').children.length === 3),
    true,
    'Mixed 3P Standard match should launch with 3 seats'
  );
  const stdSeatLabels = byId.get('scoreboard').children.map((c) => c.textContent);
  assert.equal(stdSeatLabels.filter((t) => /AI/i.test(t)).length, 1, 'Mixed 3P Standard should have 1 AI seat and 2 Human seats');
  byId.get('btn-back-home').click();

  // Item Mode also allows mixing Humans + AI via per-seat toggles
  document.querySelector('[data-launch-mode="ITEM_MODE"]').click();
  byId.get('cfg-players').value = '3';
  byId.get('cfg-players').dispatchEvent({ type: 'change', target: byId.get('cfg-players') });
  const itemSeat2HumanBtn = byId.get('cfg-seat-roster-list')
    .querySelectorAll('.seat-kind-btn')
    .find((b) => b.dataset.seatIndex === '1' && b.dataset.seatKind === 'HUMAN');
  assert.ok(itemSeat2HumanBtn, 'Item Mode must expose Human/AI toggle for Seat 2');
  itemSeat2HumanBtn.click();
  assert.match(byId.get('cfg-seat-roster-summary').textContent, /2 Humans.*1 AI/);
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  assert.equal(
    await waitForCondition(() => !byId.get('screen-match').classList.contains('hidden') && byId.get('scoreboard').children.length === 3),
    true,
    'Mixed 3P Item Mode should launch with 3 seats'
  );
  const itemSeatLabels = byId.get('scoreboard').children.map((c) => c.textContent);
  assert.equal(itemSeatLabels.filter((t) => /AI/i.test(t)).length, 1, 'Mixed 3P Item Mode should have 1 AI seat and 2 Human seats');
  byId.get('btn-back-home').click();

  // 5. Browser Multiplayer menu includes SHIFTY and never mixes Free-for-All + Growing Board (FFA_GROWING)
  byId.get('btn-home-play-friends').click();
  const hostModesDefault = byId.get('mp-host-mode').children.map((o) => o.value);
  const lobbyModesDefault = byId.get('mp-lobby-mode').children.map((o) => o.value);
  assert.equal(hostModesDefault.includes('SHIFTY'), true, 'Browser multiplayer host mode list must include SHIFTY');
  assert.equal(lobbyModesDefault.includes('SHIFTY'), true, 'Browser multiplayer lobby mode list must include SHIFTY');
  assert.equal(hostModesDefault.includes('FFA_GROWING'), false, 'Browser multiplayer host mode list must not mix FFA and Growing Board');
  assert.equal(lobbyModesDefault.includes('FFA_GROWING'), false, 'Browser multiplayer lobby mode list must not mix FFA and Growing Board');

  // Even after expanding In-Development modes, FFA_GROWING must stay absent
  byId.get('btn-mp-host-in-dev-toggle').click();
  assert.equal(byId.get('mp-host-mode').children.map((o) => o.value).includes('FFA_GROWING'), false, 'FFA_GROWING must stay excluded even when Labs modes are expanded');
  byId.get('btn-mp-host-in-dev-toggle').click();

  // Selecting SHIFTY in Multiplayer Host reveals Shifty options, hides Board Preset, and starts a Local Tab Shifty match with 1 AI bot
  byId.get('mp-tab-local').click();
  byId.get('mp-host-mode').value = 'SHIFTY';
  byId.get('mp-host-mode').dispatchEvent({ type: 'change', target: byId.get('mp-host-mode') });
  assert.equal(byId.get('mp-host-preset-field').classList.contains('hidden'), true, 'SHIFTY multiplayer hides generic Board Preset');
  assert.equal(byId.get('mp-host-shifty-options').classList.contains('hidden'), false, 'SHIFTY multiplayer shows Shifty Mode Options');
  byId.get('mp-shifty-size').value = '9';
  byId.get('btn-mp-host').click();
  assert.equal(
    await waitForCondition(() => !byId.get('mp-lobby-view').classList.contains('hidden')),
    true,
    'Hosting a SHIFTY Local Tab room should enter lobby view'
  );
  assert.equal(byId.get('mp-lobby-mode').value, 'SHIFTY');
  byId.get('mp-lobby-bots').value = '1';
  byId.get('mp-lobby-bots').dispatchEvent({ type: 'change', target: byId.get('mp-lobby-bots') });
  assert.equal(await waitForCondition(() => !byId.get('btn-mp-start').disabled), true);
  byId.get('btn-mp-start').click();
  assert.equal(
    await waitForCondition(() => !byId.get('screen-match').classList.contains('hidden') && byId.get('board-grid').children.length === 81),
    true,
    'Starting a 9x9 SHIFTY browser multiplayer room must launch an 81-cell Shifty match'
  );
  byId.get('btn-mp-leave').click();
});

test('Touch targets >= 44px, standalone Shifty without duplicate preset, reload persistence, Daily badges, PWA manifest/SW, and Replay export', async () => {
  // 1. CSS touch target minimums (>= 44px) for Gridlock chips and seat toggle buttons
  const glChipBlock = stylesCss.match(/\.gl-size-chip\s*\{[^}]*\}/)?.[0] || '';
  assert.match(glChipBlock, /min-height:\s*44px/, '.gl-size-chip must meet >= 44px touch target minimum');
  const seatKindBlock = stylesCss.match(/\.seat-kind-btn\s*\{[^}]*\}/)?.[0] || '';
  assert.match(seatKindBlock, /min-height:\s*44px/, '.seat-kind-btn must meet >= 44px touch target minimum');

  // 2. PWA files exist and index.html links manifest.webmanifest
  const manifestPath = 'web/src/wasmJsMain/resources/manifest.webmanifest';
  const swPath = 'web/src/wasmJsMain/resources/sw.js';
  const iconPath = 'web/src/wasmJsMain/resources/icon.svg';
  assert.equal(fs.existsSync(manifestPath), true, 'manifest.webmanifest must exist');
  assert.equal(fs.existsSync(swPath), true, 'sw.js must exist');
  assert.equal(fs.existsSync(iconPath), true, 'icon.svg must exist');
  const manifestJson = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
  assert.equal(manifestJson.display, 'standalone');
  assert.match(indexHtml, /rel="manifest" href="manifest\.webmanifest"/);

  // 3. Shifty Mode is strictly standalone and NOT duplicated inside Standard preset dropdowns
  const session1 = await bootApp('');
  const cfgPresets = session1.byId.get('cfg-preset').children.map((o) => o.value);
  const mpPresets = session1.byId.get('mp-host-preset').children.map((o) => o.value);
  assert.equal(cfgPresets.includes('SHIFTY_BOARD'), false, 'SHIFTY_BOARD must not be duplicated in cfg-preset');
  assert.equal(mpPresets.includes('SHIFTY_BOARD'), false, 'SHIFTY_BOARD must not be duplicated in mp-host-preset');
  assert.ok(session1.document.querySelector('[data-launch-mode="SHIFTY"]'), 'New game sheet must launch standalone SHIFTY mode');

  // 4. Active match persistence across simulated full browser reload + Replay HTML/JSON export
  session1.byId.get('btn-quick-play').click();
  assert.equal(
    await waitForCondition(() => !session1.byId.get('screen-match').classList.contains('hidden') && session1.byId.get('board-grid').children.length === 225),
    true
  );
  // Make a move via Hint + Play (or Pass) so turns > 1 and AI responds
  session1.byId.get('btn-hint').click();
  await new Promise((r) => setTimeout(r, 60));
  if (!session1.byId.get('btn-play').disabled) {
    session1.byId.get('btn-play').click();
  } else {
    session1.byId.get('btn-pass').click();
  }
  assert.equal(
    await waitForCondition(() => {
      const raw = session1.localStorage.getItem('cw-active-match');
      if (!raw) return false;
      const parsed = JSON.parse(raw);
      return Array.isArray(parsed.actions) && parsed.actions.length >= 2;
    }, 100),
    true,
    'Active match journal should persist human + AI turns to localStorage'
  );
  const preReloadScoreText = session1.byId.get('scoreboard').textContent;
  const preReloadPlacedCount = session1.byId.get('board-grid').querySelectorAll('.board-tile').length;

  // Replay HTML + JSON export works from Match overflow menu
  assert.equal(session1.byId.get('btn-export-replay-html').classList.contains('hidden'), false);
  assert.equal(session1.byId.get('btn-export-replay-json').classList.contains('hidden'), false);
  session1.byId.get('btn-export-replay-html').click();
  assert.equal(session1.sandbox.window.__lastReplayExport?.format, 'html');
  assert.match(session1.sandbox.window.__lastReplayExport?.content || '', /<!doctype html>/i);
  session1.byId.get('btn-export-replay-json').click();
  assert.equal(session1.sandbox.window.__lastReplayExport?.format, 'json');
  assert.equal(JSON.parse(session1.sandbox.window.__lastReplayExport.content).format, 'competitive-words-replay-v1');

  // Simulate full browser reload with persisted localStorage
  const persistedActiveRaw = session1.localStorage.getItem('cw-active-match');
  const reloadedDom = buildDomFromIndexHtml('');
  reloadedDom.localStorage.setItem('cw-active-match', persistedActiveRaw);
  vm.runInNewContext(appJsSource, reloadedDom.sandbox, { filename: 'app.js' });
  assert.equal(
    await waitForCondition(() => reloadedDom.fetchedUrls.includes('lexicons/bundled/en-open.lex')),
    true
  );
  assert.equal(reloadedDom.byId.get('home-resume-section').classList.contains('hidden'), false, 'Reloaded Home screen must show saved game Continue card');
  assert.equal(reloadedDom.byId.get('home-resume-badge').textContent, 'Saved Game');
  assert.equal(reloadedDom.byId.get('btn-home-resume-discard').classList.contains('hidden'), false);

  // Clicking Continue restores the exact match state into Wasm
  reloadedDom.byId.get('btn-home-resume').click();
  assert.equal(
    await waitForCondition(() =>
      !reloadedDom.byId.get('screen-match').classList.contains('hidden') &&
      reloadedDom.byId.get('board-grid').children.length === 225
    ),
    true,
    'Clicking Continue after reload must restore the match screen'
  );
  assert.equal(reloadedDom.byId.get('scoreboard').textContent, preReloadScoreText, 'Restored match must preserve exact scores');
  assert.equal(reloadedDom.byId.get('board-grid').querySelectorAll('.board-tile').length, preReloadPlacedCount, 'Restored match must preserve exact board tiles');

  // Finishing the match exposes Export Replay in Game Over banner and clears cw-active-match
  reloadedDom.byId.get('btn-resign').click();
  assert.equal(await waitForCondition(() => !reloadedDom.byId.get('gameover-banner').classList.contains('hidden')), true);
  assert.ok(reloadedDom.byId.get('gameover-banner').querySelector('[data-export-replay="html"]'), 'Game Over banner should offer Export Replay button');
  assert.equal(reloadedDom.localStorage.getItem('cw-active-match'), null, 'Finished match must clear saved in-progress match');

  // 5. Daily tab progress badges & stars: complete Daily Gridlock 5x5 -> badge appears on Daily tab and hides Replay export in Gridlock
  reloadedDom.byId.get('btn-back-home').click();
  reloadedDom.document.querySelector('[data-home-tab="daily"]').click();
  reloadedDom.document.querySelector('[data-quick-launch="GRIDLOCK_SMALL"]').click();
  assert.equal(
    await waitForCondition(() => !reloadedDom.byId.get('screen-match').classList.contains('hidden') && reloadedDom.byId.get('gridlock-stage').querySelectorAll('.gl-cell').length === 25),
    true
  );
  assert.equal(reloadedDom.byId.get('btn-export-replay-html').classList.contains('hidden'), true, 'Gridlock hides Replay HTML export');
  assert.equal(reloadedDom.byId.get('btn-export-replay-json').classList.contains('hidden'), true, 'Gridlock hides Replay JSON export');
  reloadedDom.byId.get('btn-mode-extra').click(); // Submit Score
  assert.equal(await waitForCondition(() => !reloadedDom.byId.get('gameover-banner').classList.contains('hidden')), true);

  reloadedDom.byId.get('btn-back-home').click();
  reloadedDom.document.querySelector('[data-home-tab="daily"]').click();
  const glSmallBtn = reloadedDom.document.querySelector('[data-quick-launch="GRIDLOCK_SMALL"]');
  const glSmallBadge = glSmallBtn?.querySelector('[data-daily-badge="GRIDLOCK_SMALL"]');
  assert.ok(glSmallBadge, 'Daily tab must display completion badge on 5x5 Gridlock after finishing');
  assert.match(glSmallBadge.textContent, /[★☆✓]/, 'Daily completion badge should include star or check rating');
  assert.ok(reloadedDom.localStorage.getItem('cw-daily-progress'), 'Daily progress must be saved to localStorage');
});










test('A saved game survives a failed resume and Rack Practice', async () => {
  const saved = () => session.localStorage.getItem('cw-active-match');
  let session = await bootApp('');
  session.byId.get('btn-quick-play').click();
  assert.equal(await waitForCondition(() => saved() !== null), true);
  session.byId.get('btn-pass').click();
  assert.equal(await waitForCondition(() => JSON.parse(saved()).actions.length >= 2, 200), true);
  const save = saved();
  assert.ok(JSON.parse(save).actions[1].decisions?.length, 'The AI turn must be saved with the move it chose');
  const scores = session.byId.get('scoreboard').textContent;

  // The dictionary download fails while resuming: back to Home, save intact, reason shown, and a retry works.
  session = buildDomFromIndexHtml('');
  session.localStorage.setItem('cw-active-match', save);
  const realFetch = session.sandbox.fetch;
  let offline = true;
  session.sandbox.fetch = async (url) => {
    if (offline && String(url).includes('.lex')) throw new Error('offline');
    return realFetch(url);
  };
  vm.runInNewContext(appJsSource, session.sandbox, { filename: 'app.js' });
  assert.equal(await waitForCondition(() => !session.byId.get('home-resume-section').classList.contains('hidden')), true);
  session.byId.get('btn-home-resume').click();
  assert.equal(await waitForCondition(() => /still saved/.test(session.byId.get('home-resume-scores').textContent)), true);
  assert.equal(session.byId.get('screen-home').classList.contains('hidden'), false);
  assert.equal(saved(), save, 'A failed resume must not touch the save');

  offline = false;
  // Rack Practice can't be saved, so it must leave the saved game alone and Home must still offer it.
  session.byId.get('btn-tools-practice').click();
  assert.equal(await waitForCondition(() => !session.byId.get('practice-stage').classList.contains('hidden')), true);
  assert.equal(saved(), save, 'Rack Practice must not delete the saved game');
  session.byId.get('btn-back-home').click();
  assert.equal(session.byId.get('home-resume-badge').textContent, 'Saved Game');
  session.byId.get('btn-home-resume').click();
  assert.equal(await waitForCondition(() => session.byId.get('scoreboard').textContent === scores, 200), true, 'The saved game must resume');
});

test('A guest who loses the host cannot play on into their own earlier game', async () => {
  let guestMp;
  const ctx = buildDomFromIndexHtml('');
  const BaseManager = ctx.sandbox.CwMultiplayerManager;
  ctx.sandbox.window.CwMultiplayerManager = class extends BaseManager {
    constructor(options) {
      super(options);
      guestMp = this;
    }
  };
  vm.runInNewContext(appJsSource, ctx.sandbox, { filename: 'app.js' });
  const { byId, localStorage } = ctx;
  assert.equal(await waitForCondition(() => Boolean(guestMp) && ctx.fetchedUrls.includes('lexicons/bundled/en-open.lex')), true);
  byId.get('btn-quick-play').click();
  assert.equal(await waitForCondition(() => localStorage.getItem('cw-active-match') !== null), true);
  const save = localStorage.getItem('cw-active-match');

  // The host's match, on this guest's turn.
  const hosted = JSON.parse(globalThis.cwWasm.getState()).state;
  hosted.seats[0].displayName = 'Gus';
  hosted.seats[1].displayName = 'Hanna';
  Object.assign(guestMp, { role: 'GUEST', roomCode: 'K7M9PQ', hostPeerId: 'web-host', mySeatIndex: 0, status: 'LOBBY' });
  await guestMp.handleGuestMessage('web-host', { kind: 'match_started', seatIndex: 0, seatToken: 'seat-1', state: hosted });
  assert.equal(byId.get('btn-pass').disabled, false);
  assert.equal(guestMp.seatTokenStore.get('K7M9PQ'), 'seat-1');
  assert.equal(guestMp.seatTokenStore.get('OTHER1'), null);

  guestMp.setStatus('DISCONNECTED', 'Disconnected from room.');
  assert.equal(byId.get('btn-pass').disabled, true);
  assert.equal(byId.get('mp-join-code').value, 'K7M9PQ');
  byId.get('btn-pass').click();
  await new Promise((r) => setTimeout(r, 400));
  assert.match(byId.get('scoreboard').textContent, /Hanna/);
  assert.equal(JSON.parse(globalThis.cwWasm.getState()).state.turnNumber, 1, 'The earlier solo game must not advance');

  // Home offers the solo game again.
  byId.get('btn-back-home').click();
  assert.equal(byId.get('home-resume-badge').textContent, 'Saved Game');
  assert.equal(localStorage.getItem('cw-active-match'), save);
});

test('A finished room match leads back to the lobby, never out of the room', async () => {
  let room;
  const ctx = buildDomFromIndexHtml('');
  const BaseManager = ctx.sandbox.CwMultiplayerManager;
  ctx.sandbox.window.CwMultiplayerManager = class extends BaseManager {
    constructor(options) {
      super(options);
      room = this;
    }
  };
  vm.runInNewContext(appJsSource, ctx.sandbox, { filename: 'app.js' });
  const { byId } = ctx;
  assert.equal(await waitForCondition(() => Boolean(room) && ctx.fetchedUrls.includes('lexicons/bundled/en-open.lex')), true);
  byId.get('btn-quick-play').click();
  assert.equal(await waitForCondition(() => ctx.localStorage.getItem('cw-active-match') !== null), true);
  const finished = { ...JSON.parse(globalThis.cwWasm.getState()).state, status: 'FINISHED' };
  const labels = () => byId.get('gameover-banner').querySelectorAll('button').map((b) => b.textContent);
  const press = (text) => byId.get('gameover-banner').querySelectorAll('button').find((b) => b.textContent === text).click();
  const lobbyOpen = () => !byId.get('modal-multiplayer').classList.contains('hidden');

  // As a guest: no Play Again, which would leave the room, before or after the host goes back to the lobby.
  Object.assign(room, { role: 'GUEST', roomCode: 'K7M9PQ', hostPeerId: 'web-host', mySeatIndex: 0, status: 'LOBBY' });
  await room.handleGuestMessage('web-host', { kind: 'match_started', seatIndex: 0, state: finished });
  assert.equal(lobbyOpen(), false);
  assert.equal(labels().includes('Room Lobby'), true);
  assert.equal(labels().includes('Play Again'), false);
  await room.handleGuestMessage('web-host', { kind: 'back_to_lobby' });
  assert.equal(lobbyOpen(), true);
  assert.equal(labels().includes('Play Again'), false);
  room.leaveRoom();
  assert.equal(labels().includes('Room Lobby'), false);
  assert.equal(labels().includes('Play Again'), true);

  // As the host: Shifty's settings don't follow the room into a Standard game with another board.
  byId.get('modal-multiplayer').classList.add('hidden');
  Object.assign(room, {
    role: 'HOST', roomCode: 'K7M9PQ', status: 'IN_MATCH', hostPeerId: room.peerId,
    humanPeers: [{ peerId: room.peerId, displayName: 'Hanna', ready: true, isHost: true, connected: true }]
  });
  await room.updateMatchConfig({ gameMode: 'SHIFTY', preset: 'SHIFTY_BOARD', shiftyOverrideActive: true, boardSize: 9 });
  room.callbacks.onMatchStarted({ role: 'HOST', seatIndex: 0, state: finished });
  assert.equal(labels().includes('Rematch Room'), true);
  press('Back to Lobby');
  assert.equal(await waitForCondition(() => room.status === 'LOBBY' && lobbyOpen()), true);
  assert.equal(labels().includes('Rematch Room'), true);
  assert.equal(byId.get('mp-lobby-preset-field').classList.contains('hidden'), true);
  byId.get('mp-lobby-mode').value = 'STANDARD';
  byId.get('mp-lobby-mode').dispatchEvent({ type: 'change', target: byId.get('mp-lobby-mode') });
  assert.equal(await waitForCondition(() => room.matchConfig.gameMode === 'STANDARD'), true);
  assert.notEqual(room.matchConfig.preset, 'SHIFTY_BOARD');
  assert.equal(room.matchConfig.shiftyOverrideActive, false);
  assert.equal(byId.get('mp-lobby-preset-field').classList.contains('hidden'), false);
  room.leaveRoom();
});

test('A match joined in the browser never changes Elo, even after a solo game against the computer', async () => {
  let guestMp;
  const ctx = buildDomFromIndexHtml('');
  const BaseManager = ctx.sandbox.CwMultiplayerManager;
  ctx.sandbox.window.CwMultiplayerManager = class extends BaseManager {
    constructor(options) {
      super(options);
      guestMp = this;
    }
  };
  vm.runInNewContext(appJsSource, ctx.sandbox, { filename: 'app.js' });
  const { byId, localStorage, document } = ctx;
  assert.equal(await waitForCondition(() => Boolean(guestMp) && ctx.fetchedUrls.includes('lexicons/bundled/en-open.lex')), true);
  byId.get('btn-quick-play').click();
  assert.equal(await waitForCondition(() => localStorage.getItem('cw-active-match') !== null), true);

  const hosted = JSON.parse(globalThis.cwWasm.getState()).state;
  hosted.seats[1].kind = 'HUMAN';
  Object.assign(guestMp, { role: 'GUEST', roomCode: 'K7M9PQ', hostPeerId: 'web-host', mySeatIndex: 0, status: 'LOBBY' });
  await guestMp.handleGuestMessage('web-host', { kind: 'match_started', seatIndex: 0, seatToken: 'seat-1', state: hosted });
  const finished = structuredClone(hosted);
  finished.status = 'FINISHED';
  finished.seats[0].score = 200;
  finished.seats[1].score = 100;
  await guestMp.handleGuestMessage('web-host', { kind: 'state_sync', seatIndex: 0, state: finished });
  byId.get('btn-back-home').click();
  document.querySelector('[data-home-tab="you"]').click();
  assert.match(byId.get('stat-games').textContent, /1/, 'The match itself is recorded');
  assert.match(byId.get('stat-elo').textContent, /1200/);
});

test('A Daily started before midnight resumes on the date it was started', async () => {
  const session = await bootApp('');
  const { document, localStorage } = session;
  const saved = () => JSON.parse(localStorage.getItem('cw-active-match') || 'null');
  for (const [mode, key] of [['DAILY_MATCH', null], ['DAILY_BRIDGE', 'bridge'], ['DAILY_BOARD_CLEAR', 'boardClear']]) {
    localStorage.removeItem('cw-active-match');
    document.querySelector(`[data-quick-launch="${mode}"]`).click();
    assert.equal(await waitForCondition(() => saved()?.config.gameMode === mode, 200), true, `${mode} must be saved`);
    const live = JSON.parse(globalThis.cwWasm.getState()).state;
    const isoDate = key ? live[key].isoDate : live.dailyIsoDate;
    assert.match(isoDate, /^\d{4}-\d{2}-\d{2}$/);
    assert.equal(saved().config.isoDate, isoDate, `${mode} must save its date`);
    session.byId.get('btn-back-home').click();
  }

  // A save from an earlier day, made before the date was stored, still shows the date in its title.
  const old = saved();
  delete old.config.isoDate;
  old.summary.title = old.summary.title.replace(/\d{4}-\d{2}-\d{2}/, '2026-01-05');
  assert.match(old.summary.title, /2026-01-05/);
  const later = await bootApp('', { 'cw-active-match': JSON.stringify(old) });
  later.byId.get('btn-home-resume').click();
  assert.equal(await waitForCondition(() => !later.byId.get('screen-match').classList.contains('hidden') &&
    JSON.parse(globalThis.cwWasm.getState()).state.boardClear?.isoDate === '2026-01-05', 200), true);
});

test('A custom word list is used for its own match and its rematch only', async () => {
  const { byId, fetchedUrls } = await bootApp('');
  await waitForCondition(() => JSON.parse(globalThis.cwWasm.lookupWordInLanguage('QUARTZ', 'en')).valid === true, 200);
  const isWord = (w) => JSON.parse(globalThis.cwWasm.lookupWordInLanguage(w, 'en')).valid === true;
  assert.equal(isWord('QUARTZ'), true);
  byId.get('btn-quick-customize').click();
  byId.get('cfg-custom-dict').dispatchEvent({
    type: 'change',
    target: { files: [{ name: 'mine.txt', async arrayBuffer() { return new TextEncoder().encode('ZZZZZ\nAA\nEE\n').buffer; } }] }
  });
  byId.get('cfg-mode').value = 'SOLO_SOLITAIRE';
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  assert.equal(await waitForCondition(() => isWord('ZZZZZ')), true);
  assert.equal(isWord('QUARTZ'), false);

  // Play Again keeps the list.
  await waitForCondition(() => !byId.get('btn-resign').disabled);
  byId.get('btn-resign').click();
  assert.equal(await waitForCondition(() => !byId.get('gameover-banner').classList.contains('hidden')), true);
  byId.get('gameover-banner').querySelectorAll('button').find((b) => b.textContent === 'Play Again').click();
  assert.equal(await waitForCondition(() => byId.get('gameover-banner').classList.contains('hidden')), true);
  assert.equal(isWord('ZZZZZ'), true);

  // Any other game goes back to the real dictionary.
  byId.get('btn-back-home').click();
  const fetches = fetchedUrls.length;
  byId.get('btn-quick-play').click();
  assert.equal(await waitForCondition(() => isWord('QUARTZ'), 200), true);
  assert.equal(isWord('ZZZZZ'), false);
  assert.ok(fetchedUrls.length > fetches);
});

test('Two people sharing a device with a computer player get the Pass to screen', async () => {
  const { byId } = await bootApp('');
  byId.get('btn-quick-customize').click();
  byId.get('cfg-players').value = '3';
  byId.get('cfg-players').dispatchEvent({ type: 'change', target: byId.get('cfg-players') });
  byId.get('cfg-mode').value = 'MIXED';
  byId.get('cfg-mode').dispatchEvent({ type: 'change', target: byId.get('cfg-mode') });
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  assert.equal(await waitForCondition(() => byId.get('scoreboard').children.length === 3), true);
  const handoffShown = () => !byId.get('modal-handoff').classList.contains('hidden');
  const engine = () => JSON.parse(globalThis.cwWasm.getState()).state;
  assert.deepEqual(engine().seats.map((s) => s.kind), ['HUMAN', 'HUMAN', 'AI']);

  await waitForCondition(() => !byId.get('btn-pass').disabled);
  byId.get('btn-pass').click();
  assert.equal(await waitForCondition(handoffShown), true, 'The second person must be prompted before their tiles show');
  byId.get('btn-handoff-reveal').click();
  assert.equal(handoffShown(), false);

  byId.get('btn-pass').click();
  assert.equal(await waitForCondition(() => engine().activeIsAi), true);
  assert.equal(byId.get('rack-row').children.length, 0, 'No tiles may show while the computer plays');
  assert.equal(await waitForCondition(handoffShown, 200), true, 'The first person must be prompted after the computer plays');
  byId.get('btn-handoff-reveal').click();
  assert.equal(byId.get('rack-row').children.length, 7);
});

/** Browser history for one tab: go() lands in a later task and fires popstate, as in a real browser. */
function fakeHistory(win, entries = [{ state: null }]) {
  let index = entries.length - 1;
  const pop = () => win.dispatchEvent({ type: 'popstate', state: entries[index].state });
  return {
    get state() { return entries[index].state; },
    get index() { return index; },
    leftSite: false,
    pushState(state) { entries.splice(++index, Infinity, { state }); },
    replaceState(state) { entries[index] = { state }; },
    go(delta) {
      setTimeout(() => {
        if (index + delta < 0) { this.leftSite = true; return; }
        index = Math.min(index + delta, entries.length - 1);
        pop();
      }, 0);
    },
    back() { this.go(-1); },
    followInPageLink() { entries.splice(++index, Infinity, { state: null }); pop(); }
  };
}

const settle = () => new Promise((r) => setTimeout(r, 30));

test('The browser Back button closes the top window, then the match, and only then leaves the site', async () => {
  const { sandbox, byId } = await bootApp('', {}, (win) => { win.history = fakeHistory(win); });
  const { history } = sandbox.window;
  const shown = (id) => !byId.get(id).classList.contains('hidden');
  const back = async () => { history.back(); await settle(); };

  byId.get('btn-home-new-game').click();
  await settle();
  assert.equal(history.index, 1);
  byId.get('btn-quick-play').click();
  assert.equal(await waitForCondition(() => shown('screen-match') && byId.get('rack-row').children.length === 7), true);
  await settle();
  assert.equal(history.index, 1, 'Swapping the New game window for the match keeps one entry');

  byId.get('btn-display').click();
  await settle();
  assert.equal(history.index, 2);
  await back();
  assert.equal(shown('modal-display'), false);
  assert.equal(shown('screen-match'), true);

  // Closing a window with its own button takes its entry away too, so no Back press does nothing.
  byId.get('btn-display').click();
  await settle();
  byId.get('modal-display').dispatchEvent({ type: 'click', target: byId.get('modal-display') });
  await settle();
  assert.equal(shown('modal-display'), false);
  assert.equal(history.index, 1);

  // "Skip to main content" adds an entry of the browser's own; it must not close the match.
  history.followInPageLink();
  await settle();
  assert.equal(shown('screen-match'), true);

  byId.get('btn-back-home').click();
  await settle();
  assert.equal(shown('screen-home'), true);
  assert.equal(history.index, 0);

  byId.get('btn-home-resume').click();
  await settle();
  await back();
  assert.equal(shown('screen-home'), true);
  assert.equal(history.leftSite, false);
  await back();
  assert.equal(history.leftSite, true);
});

test('After a reload with a match and a window open, one Back press at Home leaves the site', async () => {
  const beforeReload = [0, 1, 2].map((cwDepth) => ({ state: { cwDepth } }));
  const { sandbox, byId } = await bootApp('', {}, (win) => { win.history = fakeHistory(win, beforeReload); });
  const { history } = sandbox.window;
  await settle();
  assert.equal(byId.get('screen-home').classList.contains('hidden'), false);
  assert.equal(history.index, 0);
  history.back();
  await settle();
  assert.equal(history.leftSite, true);
});

test('The app asks before it replaces or deletes an unfinished game', async () => {
  const { sandbox, byId, document, localStorage } = await bootApp('');
  const questions = [];
  let answer = false;
  const record = (win) => { win.confirm = (q) => { questions.push(q); return answer; }; };
  record(sandbox.window);
  const saved = () => JSON.parse(localStorage.getItem('cw-active-match') || 'null');

  byId.get('btn-quick-play').click();
  assert.equal(await waitForCondition(() => saved() !== null), true);
  const untouched = saved().config.seed;
  await new Promise((r) => setTimeout(r, 5));
  byId.get('btn-back-home').click();
  byId.get('btn-quick-play').click();
  assert.equal(await waitForCondition(() => saved().config.seed !== untouched), true);
  assert.deepEqual(questions, [], 'A game with no moves is replaced without a question');

  await waitForCondition(() => !byId.get('btn-pass').disabled);
  byId.get('btn-pass').click();
  assert.equal(await waitForCondition(() => saved().actions.length > 0), true);
  const played = saved().config.seed;
  byId.get('btn-back-home').click();
  byId.get('btn-quick-play').click();
  await settle();
  assert.equal(questions.length, 1);
  assert.match(questions[0], /replaces your unfinished game/);
  assert.equal(saved().config.seed, played, 'Cancel keeps the game');
  assert.equal(byId.get('screen-home').classList.contains('hidden'), false);

  // A game that is never saved leaves the saved one alone, so there is nothing to ask.
  document.querySelector('[data-quick-launch="SPEED_BLITZ"]').click();
  assert.equal(await waitForCondition(() => !byId.get('screen-match').classList.contains('hidden')), true);
  assert.equal(questions.length, 1);
  assert.equal(saved().config.seed, played);
  // Leaving the round stops its clock, which would otherwise keep this test process alive.
  byId.get('btn-back-home').click();

  const later = await bootApp('', { 'cw-active-match': localStorage.getItem('cw-active-match') });
  record(later.sandbox.window);
  later.byId.get('btn-home-resume-discard').click();
  assert.match(questions.at(-1), /Delete this saved game/);
  assert.ok(later.localStorage.getItem('cw-active-match'));
  answer = true;
  later.byId.get('btn-home-resume-discard').click();
  assert.equal(later.localStorage.getItem('cw-active-match'), null);
});

test('The app asks before a new game or a closed page ends a live room', async () => {
  let inRoom = true;
  let left = 0;
  class RoomManager extends CwMultiplayerManager {
    isActive() { return inRoom; }
    isHost() { return true; }
    leaveRoom() { left += 1; inRoom = false; }
  }
  const { sandbox, byId } = await bootApp('', {}, (win) => { win.CwMultiplayerManager = RoomManager; });
  const questions = [];
  let answer = false;
  sandbox.window.confirm = (q) => { questions.push(q); return answer; };

  const closing = () => {
    let asked = false;
    sandbox.window.dispatchEvent({ type: 'beforeunload', preventDefault() { asked = true; } });
    return asked;
  };
  assert.equal(closing(), true);

  byId.get('btn-quick-play').click();
  await settle();
  assert.equal(questions.length, 1);
  assert.match(questions[0], /ends the game for everyone/);
  assert.equal(left, 0);

  answer = true;
  byId.get('btn-quick-play').click();
  assert.equal(await waitForCondition(() => left === 1), true);
  assert.equal(closing(), false);
  byId.get('btn-back-home').click();
});

test('A first game shows a lesson that one tap skips for good, and that playing on finishes', async () => {
  const open = async (stored = {}) => {
    const page = buildDomFromIndexHtml('');
    for (const [k, v] of Object.entries(stored)) page.localStorage.setItem(k, v);
    dealPlayableRack(page.sandbox.window);
    vm.runInNewContext(appJsSource, page.sandbox, { filename: 'app.js' });
    const shown = () => !page.byId.get('lesson-card').classList.contains('hidden');
    const step = () => page.byId.get('lesson-step').textContent;
    const newGame = async () => {
      page.byId.get('btn-quick-play').click();
      assert.equal(await waitForCondition(() => page.byId.get('rack-row').children.length === 7 &&
        !page.byId.get('screen-match').classList.contains('hidden'), 200), true);
    };
    return { ...page, shown, step, newGame };
  };

  // Skip is there from the first tip. It ends the lesson in this game and in every later one.
  const skipper = await open();
  assert.equal(skipper.byId.get('home-hero-welcome').textContent, 'WELCOME');
  await skipper.newGame();
  assert.equal(skipper.shown(), true);
  assert.equal(skipper.step(), 'Tip 1 of 4');
  assert.equal(skipper.byId.get('btn-lesson-skip').textContent, 'Skip');
  skipper.byId.get('btn-lesson-skip').click();
  assert.equal(skipper.shown(), false);
  skipper.byId.get('btn-hint').click();
  assert.equal(await waitForCondition(() => !skipper.byId.get('btn-play').disabled, 200), true);
  assert.equal(skipper.shown(), false, 'Playing on does not bring it back');
  skipper.byId.get('btn-back-home').click();
  await skipper.newGame();
  assert.equal(skipper.shown(), false, 'Nor does another game');

  // Playing moves it on by itself: a placed tile, the first word, the second word, and then it is over.
  const player = await open();
  await player.newGame();
  for (const [before, after] of [['Tip 1 of 4', 'Tip 2 of 4'], ['Tip 3 of 4', 'Tip 3 of 4'], ['Tip 4 of 4', 'Tip 4 of 4']]) {
    assert.equal(player.step(), before);
    player.byId.get('btn-hint').click();
    assert.equal(await waitForCondition(() => !player.byId.get('btn-play').disabled, 200), true);
    assert.equal(player.step(), after);
    // On a phone the tip now makes way for the word's points, and comes back once the word is played.
    assert.equal(player.byId.get('lesson-card').classList.contains('gives-way'), true);
    if (before === 'Tip 4 of 4') assert.equal(player.byId.get('btn-lesson-skip').textContent, 'Got it');
    const mine = () => JSON.parse(globalThis.cwWasm.getState()).state;
    const turn = mine().turnNumber;
    player.byId.get('btn-play').click();
    assert.equal(await waitForCondition(() => mine().turnNumber >= turn + 2 && !mine().activeIsAi &&
      !player.byId.get('btn-pass').disabled, 400), true, `${before}: the computer answers`);
    if (player.shown()) assert.equal(player.byId.get('lesson-card').classList.contains('gives-way'), false);
  }
  assert.equal(player.shown(), false, 'Three words in, the lesson is over');
  assert.equal(player.localStorage.getItem('cw-first-lesson'), 'done');

  // Someone who has played before never sees it.
  const regular = await open({ 'cw-browser-stats': JSON.stringify({ games: 3 }) });
  assert.equal(regular.byId.get('home-hero-welcome').textContent, 'WELCOME BACK');
  await regular.newGame();
  assert.equal(regular.shown(), false);
});

const UI_LANGUAGE_DIR = 'web/src/wasmJsMain/resources/i18n';
const readUiLanguage = (file) => JSON.parse(fs.readFileSync(`${UI_LANGUAGE_DIR}/${file}`, 'utf8'));
const placeholders = (text) => (text.match(/\{\w\}/g) || []).sort().join('');

// Names, codes and examples that read the same in every language.
const SAME_IN_EVERY_LANGUAGE = new Set([
  'GitHub', 'Aa', 'Ctrl', 'Backspace', 'Space', 'Atkinson Hyperlegible', '15×15 Flat Standard (EN)', 'English • No Clock',
  'Dir: →', 'e.g. K7M9PQ', 'e.g. QI, ZA', 'e.g. ZYX, QUZ', 'Board ASCII / Ruleset JSON',
  'Board ASCII pattern or Ruleset JSON', 'Loading bundled lexicon manifest…',
  'Paste an Android ASCII board grid (., 2L, 3L, 4L, 2W, 3W, X, ◎) or Ruleset JSON…',
  'Host WebRTC invite code', 'Guest WebRTC reply code', 'Your WebRTC reply code',
  'Shared Kotlin engine & Material 3 design tokens · 100% in-browser WebAssembly.'
]);

test('The 13 language files hold the same texts, each with the same placeholders', () => {
  const files = fs.readdirSync(UI_LANGUAGE_DIR).sort();
  assert.deepEqual(files, ['de', 'el', 'es', 'fr', 'it', 'nl', 'pl', 'pt', 'ru', 'sv', 'uk', 'yue', 'zh'].map((l) => `${l}.json`));
  const keys = Object.keys(readUiLanguage('es.json'));
  for (const file of files) {
    const dict = readUiLanguage(file);
    assert.deepEqual(Object.keys(dict), keys, file);
    for (const [english, text] of Object.entries(dict)) {
      assert.ok(text.trim(), `${file}: ${english}`);
      assert.equal(placeholders(text), placeholders(english), `${file}: ${english} -> ${text}`);
    }
  }
});

test('Every text on the page and in the game catalog has a translation', async () => {
  const { sandbox } = await bootApp('');
  const { translate, setDictionary, missing } = sandbox.window.cwUiLanguage;
  const decode = (text) => text.replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"')
    .replace(/\s+/g, ' ').trim();
  const html = indexHtml.replace(/<!--[\s\S]*?-->/g, '').replace(/<(script|style)[\s\S]*?<\/\1>/g, '');
  const texts = [
    ...Array.from(html.matchAll(/>([^<>]+)</g), (m) => m[1]),
    ...Array.from(html.matchAll(/(?:aria-label|title|placeholder|alt)="([^"]*)"/g), (m) => m[1])
  ];
  const collect = (value, key) => {
    if (typeof value === 'string') {
      if (/^(title|shortTitle|description|welcomeMessage|name|label|summary)$/.test(key)) texts.push(value);
    } else if (value && typeof value === 'object') {
      for (const [k, v] of Object.entries(value)) collect(v, Array.isArray(value) ? key : k);
    }
  };
  const { languages, ...catalog } = JSON.parse(globalThis.cwWasm.init(1));
  collect(catalog, '');
  const wanted = [...new Set(texts.map(decode))].filter((text) => /[a-z]{2}/.test(text) && !SAME_IN_EVERY_LANGUAGE.has(text));
  assert.ok(wanted.length > 600, `Found only ${wanted.length} texts`);

  setDictionary(readUiLanguage('es.json'));
  for (const text of wanted) translate(text);
  assert.deepEqual(Array.from(missing()), [], 'Add these to every file in resources/i18n');
});

/** A page whose clock and repeating timers the test moves by hand. */
async function bootWithManualClock() {
  let room;
  let now = Date.now();
  const timers = new Set();
  const ctx = buildDomFromIndexHtml('');
  const BaseManager = ctx.sandbox.CwMultiplayerManager;
  ctx.sandbox.window.CwMultiplayerManager = class extends BaseManager {
    constructor(options) {
      super(options);
      room = this;
    }
  };
  ctx.sandbox.Date = class extends Date {
    constructor(...args) { super(...(args.length ? args : [now])); }
    static now() { return now; }
  };
  ctx.sandbox.setInterval = (fn, ms) => { const timer = { fn, ms }; timers.add(timer); return timer; };
  ctx.sandbox.clearInterval = (timer) => timers.delete(timer);
  vm.runInNewContext(appJsSource, ctx.sandbox, { filename: 'app.js' });
  assert.equal(await waitForCondition(() => Boolean(room) && ctx.fetchedUrls.includes('lexicons/bundled/en-open.lex')), true);
  /** Lets [ms] pass, with every repeating timer called just once, as for a page in the background. */
  const wakeAfter = (ms) => {
    now += ms;
    for (const { fn } of [...timers]) fn();
  };
  return { ...ctx, room, timers, wakeAfter };
}

const TURN_CLOCK_RULES = { name: 'Clock', boardWidth: 15, boardHeight: 15, clockMode: 'PER_TURN', perTurnSeconds: 60 };

test('A room keeps time for everyone while its host is on Home or in another app', async () => {
  const { room, byId, wakeAfter } = await bootWithManualClock();
  const hanna = { peerId: room.peerId, displayName: 'Hanna', ready: true, isHost: true, connected: true };
  const gus = { peerId: 'web-gus', displayName: 'Gus', ready: true, isHost: false, connected: true };
  Object.assign(room, { role: 'HOST', roomCode: 'K7M9PQ', status: 'LOBBY', hostPeerId: room.peerId, humanPeers: [hanna, gus], aiFillCount: 0 });
  await room.updateMatchConfig({ gameMode: 'STANDARD', customRuleset: JSON.stringify(TURN_CLOCK_RULES) });
  await room.startMatch();
  const engine = () => JSON.parse(globalThis.cwWasm.getState()).state;
  const secondsLeft = () => Math.round(engine().matchClock.activeRemainingMs / 1000);
  assert.equal(secondsLeft(), 60);
  wakeAfter(1000);
  assert.equal(secondsLeft(), 59, 'A slowed-down timer must not slow the clock down');

  byId.get('btn-back-home').click();
  wakeAfter(1000);
  assert.equal(secondsLeft(), 58, 'The clock runs on while the host looks at Home');
  assert.equal(engine().activeSeatIndex, 0);
  wakeAfter(60000);
  assert.equal(engine().activeSeatIndex, 1, 'A turn runs out on time in a page that wakes once a minute');

  const left = secondsLeft();
  wakeAfter(8 * 3600 * 1000);
  assert.ok(engine().turnNumber <= 4 && left > 0, 'A night with the lid closed must not play the match out');
  room.leaveRoom();
});

test('A game against the computer stops its clock on Home, even when the computer moves there', async () => {
  const { byId, document, timers } = await bootWithManualClock();
  document.querySelector('[data-quick-launch="SPEED_BLITZ"]').click();
  assert.equal(await waitForCondition(() => timers.size === 1, 200), true);
  byId.get('btn-back-home').click();
  assert.equal(timers.size, 0);

  byId.get('btn-home-new-rules').click();
  document.querySelector('[data-clock-mode="PER_TURN"]').click();
  byId.get('ruleset-editor-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  byId.get('btn-quick-play').click();
  const engine = () => JSON.parse(globalThis.cwWasm.getState()).state;
  assert.equal(await waitForCondition(() => engine().clockMode === 'PER_TURN' && !byId.get('btn-pass').disabled, 200), true);
  byId.get('btn-pass').click();
  byId.get('btn-back-home').click();
  assert.equal(await waitForCondition(() => engine().turnNumber === 3, 200), true);
  await settle();
  assert.equal(timers.size, 0, 'My turn waits until I am back at the board');
});

test('Messages the game builds are translated around their names, words and numbers', async () => {
  const { sandbox } = await bootApp('');
  const { translate, setDictionary, pick } = sandbox.window.cwUiLanguage;
  assert.equal(translate('Turn 7'), 'Turn 7', 'English needs no file');

  setDictionary(readUiLanguage('es.json'));
  for (const [english, spanish] of [
    ['Turn 7', 'Turno 7'],
    [' ✓ Won · 120 pts ', ' ✓ Ganada · 120 pts '],
    ['Hanna: Played QUIZ, ZA for +42 pts.', 'Hanna: Jugó QUIZ, ZA por +42 pts.'],
    ['Waiting for Hanna’s turn…', 'Esperando el turno de Hanna…'],
    ['Finished — Hanna wins (52 pts). Match ended by player', 'Terminada: Gana Hanna (52 pts). Partida terminada por el jugador'],
    ['A1, triple word, start zone, tile K (5 pts)', 'A1, palabra triple, zona de inicio, ficha K (5 pts)'],
    ['Shifty Board: Row 3 shifts right in 2 turns.', 'Tablero Cambiante: Fila 3 se mueve a la derecha en 2 turnos.'],
    ['Room K7M9PQ · Host', 'Sala K7M9PQ · Anfitrión'],
    ['PASS', 'PASS'] // a word on the board, not the button
  ]) assert.equal(translate(english), spanish);

  assert.equal(pick('auto', ['es-MX', 'en']), 'es');
  assert.equal(pick('auto', ['ja', 'pt-BR']), 'pt');
  assert.equal(pick('auto', ['zh-Hant-HK']), 'yue');
  assert.equal(pick('auto', ['zh-CN']), 'zh');
  assert.equal(pick('auto', ['ja']), 'en');
  assert.equal(pick('de', ['es']), 'de');
});

const liveState = () => JSON.parse(globalThis.cwWasm.getState()).state || {};

test('Sorting the tiles before a swap does not spoil the saved game', async () => {
  const first = await bootApp('');
  const saved = () => JSON.parse(first.localStorage.getItem('cw-active-match') || 'null');
  first.byId.get('btn-quick-play').click();
  assert.equal(await waitForCondition(() => saved() !== null), true);
  for (let i = 0; i < 4; i++) first.byId.get('btn-sort').click();
  assert.equal(saved().actions.filter((a) => a.kind === 'RACK_ORDER').length, 1, 'Only the last sort is kept');
  first.byId.get('btn-swap').click();
  first.byId.get('rack-row').children.slice(0, 4).forEach((tile) => tile.click());
  first.byId.get('btn-swap-confirm').click();
  assert.equal(await waitForCondition(() => saved().actions.some((a) => a.kind === 'AI_TURN'), 200), true);
  const { rack, seats, board, turnNumber } = liveState();

  const later = await bootApp('', { 'cw-active-match': JSON.stringify(saved()) });
  await waitForCondition(() => !later.byId.get('home-resume-section').classList.contains('hidden'));
  globalThis.cwWasm.startMode(JSON.stringify({ gameMode: 'CLEAR_BAG', language: 'en' }));
  later.byId.get('btn-home-resume').click();
  await waitForCondition(() => later.byId.get('rack-row').children.length === rack.length, 200);
  assert.equal(liveState().turnNumber, turnNumber, 'Every saved turn must come back');
  assert.deepEqual(liveState().rack, rack, 'The same tiles must come back, in the same order');
  assert.deepEqual(liveState().seats, seats);
  assert.deepEqual(liveState().board.tiles, board.tiles);
});

test('A Shifty game leaves Quick Play on the board that Home shows', async () => {
  const { byId, document } = await bootApp('');
  document.querySelector('[data-launch-mode="SHIFTY"]').click();
  byId.get('new-match-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  assert.equal(await waitForCondition(() => liveState().shiftyEnabled === true, 200), true);
  byId.get('btn-back-home').click();
  assert.match(byId.get('home-hero-ruleset').textContent, /Standard/);
  const { matchId } = liveState();
  byId.get('btn-quick-play').click();
  assert.equal(await waitForCondition(() => liveState().matchId !== matchId, 200), true);
  assert.equal(liveState().shiftyEnabled, false);
  assert.equal(liveState().board.width, 15);
});

test('A finished Daily Word Bridge shows as done on Home', async () => {
  const { byId, document, localStorage } = await bootApp('');
  document.querySelector('[data-quick-launch="DAILY_BRIDGE"]').click();
  assert.equal(await waitForCondition(() => liveState().modeFamily === 'DAILY_BRIDGE' && !byId.get('btn-resign').disabled, 200), true);
  byId.get('btn-resign').click();
  assert.equal(await waitForCondition(() => liveState().status === 'FINISHED'), true);
  const days = JSON.parse(localStorage.getItem('cw-daily-progress'));
  assert.equal(days[liveState().bridge.isoDate].DAILY_BRIDGE.completed, true);
  assert.equal(JSON.parse(localStorage.getItem('cw-browser-stats')).wins, 0, 'A game with no opponent is not a win');
});

test('Home moves on to the new day at midnight', async () => {
  let now = new Date(2026, 11, 30, 23, 59).getTime();
  const ctx = buildDomFromIndexHtml('');
  ctx.sandbox.Date = class extends Date {
    constructor(...args) { super(...(args.length ? args : [now])); }
    static now() { return now; }
  };
  vm.runInNewContext(appJsSource, ctx.sandbox, { filename: 'app.js' });
  const badge = ctx.byId.get('home-daily-date-badge');
  assert.equal(await waitForCondition(() => badge.textContent === '2026-12-30'), true);
  now += 2 * 60 * 1000;
  ctx.document.visibilityState = 'visible';
  ctx.document.dispatchEvent({ type: 'visibilitychange' });
  assert.equal(badge.textContent, '2026-12-31');
});

test('A game with the catch-up blank does not change Elo', async () => {
  const { byId, localStorage } = await bootApp('');
  const stats = () => JSON.parse(localStorage.getItem('cw-browser-stats') || '{}');
  const loseOneGame = async () => {
    const before = stats().games || 0;
    byId.get('btn-quick-play').click();
    assert.equal(await waitForCondition(() => liveState().status === 'IN_PROGRESS' && !byId.get('btn-resign').disabled, 200), true);
    byId.get('btn-resign').click();
    assert.equal(await waitForCondition(() => (stats().games || 0) === before + 1, 200), true);
    byId.get('btn-back-home').click();
    return stats().elo;
  };
  const rated = await loseOneGame();
  assert.ok(rated < 1200, 'An ordinary loss costs Elo');
  byId.get('btn-home-new-rules').click();
  byId.get('re-handicap-blank-enabled').checked = true;
  byId.get('re-handicap-blank-enabled').dispatchEvent({ type: 'change', target: byId.get('re-handicap-blank-enabled') });
  byId.get('ruleset-editor-form').dispatchEvent({ type: 'submit', preventDefault() {} });
  assert.equal(await loseOneGame(), rated);
});

test('A co-op game ends with a shared score, not a winner', async () => {
  const { byId, localStorage } = await bootApp('');
  byId.get('btn-quick-play').click();
  assert.equal(await waitForCondition(() => localStorage.getItem('cw-active-match') !== null), true);
  const { sandbox } = await bootApp('', {}, (win) => {
    const engine = win.cwWasm;
    win.cwWasm = {
      ...engine,
      startMode: (config) => {
        const res = JSON.parse(engine.startMode(config));
        Object.assign(res.state, { status: 'FINISHED', special: { kind: 'COOP_CROSSWORD', coopVictory: true } });
        res.state.seats[0].score = 200;
        res.state.seats[1].score = 170;
        return JSON.stringify(res);
      }
    };
  });
  sandbox.document.getElementById('btn-quick-play').click();
  const banner = sandbox.document.getElementById('gameover-banner');
  assert.equal(await waitForCondition(() => /370/.test(banner.textContent)), true);
  assert.doesNotMatch(banner.textContent, /wins/);
});

/** A two-player game under Steal Blank rules, with a blank on the board standing for a letter on the rack. */
function startWithStealableBlank(win) {
  const engine = win.cwWasm;
  const parse = (json) => JSON.parse(json);
  win.cwWasm = {
    ...engine,
    startMode: (config) => {
      const rules = { name: 'Steal', boardWidth: 15, boardHeight: 15, allowStealBlank: true };
      for (let seed = 1; seed < 5000; seed++) {
        engine.startMode(JSON.stringify({ ...parse(config), mode: 'PASS_AND_PLAY', customRuleset: JSON.stringify(rules), seed }));
        const rack = parse(engine.getStateForSeat(0)).state.rack;
        const next = parse(engine.getStateForSeat(1)).state.rack;
        const blank = rack.find((t) => t.isBlank);
        const a = rack.find((t) => t.symbol === 'A');
        const s = next.find((t) => t.symbol === 'S');
        if (!blank || !a || !s) continue;
        const placements = [{ x: 7, y: 7, tileId: a.id, blank: '' }, { x: 8, y: 7, tileId: blank.id, blank: 'S' }];
        const played = parse(engine.applySeatAction(-1, JSON.stringify({ type: 'PLAY', placements })));
        if (played.ok) return JSON.stringify({ ok: true, state: played.state });
      }
      throw new Error('No such deal');
    }
  };
}

test('Steal Blank rules let a browser player take a blank off the board and play it', async () => {
  const { byId } = await bootApp('', {}, startWithStealableBlank);
  byId.get('btn-quick-play').click();
  assert.equal(await waitForCondition(() => byId.get('board-grid').children.length === 225, 200), true);
  const engine = () => JSON.parse(globalThis.cwWasm.getState()).state;
  const cell = (x, y) => byId.get('board-grid').children[y * 15 + x];
  const rackIds = () => engine().rack.map((t) => t.id);
  const blankId = engine().board.tiles.find((t) => t.isBlank).tileId;
  const boardTile = (x, y) => cell(x, y).querySelector('.board-tile');
  assert.equal(boardTile(8, 7).classList.contains('is-stealable'), true);

  // Taking it shows the blank on the rack; tapping again, or Recall, puts everything back.
  const blankOnRack = () => byId.get('rack-row').children.some((t) => /Blank tile/.test(t.getAttribute('aria-label')));
  assert.equal(blankOnRack(), false);
  cell(8, 7).click();
  assert.equal(blankOnRack(), true);
  assert.equal(boardTile(8, 7).classList.contains('is-taken-blank'), true);
  cell(8, 7).click();
  assert.equal(blankOnRack(), false);
  cell(8, 7).click();
  byId.get('btn-recall').click();
  assert.equal(blankOnRack(), false);
  assert.equal(boardTile(8, 7).classList.contains('is-stealable'), true);

  cell(8, 7).click();
  cell(9, 7).click();
  byId.get('blank-grid').children.find((b) => b.textContent === 'S').click();
  assert.equal(byId.get('btn-play').disabled, false, 'ASS is a word');
  byId.get('btn-play').click();
  assert.equal(await waitForCondition(() => engine().board.tiles.length === 3), true);
  assert.equal(engine().board.tiles.find((t) => t.x === 8).isBlank, false);
  assert.equal(engine().board.tiles.find((t) => t.x === 9).tileId, blankId);
  assert.equal(rackIds().includes(blankId), false);
});

test('A hint that takes a blank off the board can be played as shown', async () => {
  const { byId } = await bootApp('', {}, (win) => {
    startWithStealableBlank(win);
    const engine = win.cwWasm;
    win.cwWasm = {
      ...engine,
      suggestSeatHint: () => {
        const { board, rack } = JSON.parse(engine.getState()).state;
        const blank = board.tiles.find((t) => t.isBlank);
        const s = rack.find((t) => t.symbol === 'S');
        return JSON.stringify({
          ok: true, found: true, score: 3, words: ['ASS'],
          placements: [{ x: 9, y: 7, tileId: blank.tileId, blank: 'S' }],
          blankExchanges: [{ x: 8, y: 7, tileId: s.id }]
        });
      }
    };
  });
  byId.get('btn-quick-play').click();
  assert.equal(await waitForCondition(() => byId.get('board-grid').children.length === 225, 200), true);
  byId.get('btn-hint').click();
  assert.equal(await waitForCondition(() => !byId.get('btn-play').disabled), true);
  byId.get('btn-play').click();
  assert.equal(await waitForCondition(() => JSON.parse(globalThis.cwWasm.getState()).state.board.tiles.length === 3), true);
});
