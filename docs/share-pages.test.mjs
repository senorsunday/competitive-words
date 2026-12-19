import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import vm from "node:vm";

const ROUTES = ["join", "replay", "ruleset", "turn"];
const DOCS_DIR = path.dirname(fileURLToPath(import.meta.url));

function loadPage(route) {
  const htmlPath = path.join(DOCS_DIR, route, "index.html");
  const html = fs.readFileSync(htmlPath, "utf8");
  const scriptMatch = html.match(/<script>([\s\S]*?)<\/script>/);
  assert.ok(scriptMatch, `Expected inline <script> in docs/${route}/index.html`);
  return { html, script: scriptMatch[1] };
}

function runPageScript(script, { search = "", hash = "" }) {
  const makeEl = (initialHidden = false) => {
    const attrs = new Map();
    const listeners = new Map();
    return {
      hidden: initialHidden,
      textContent: "",
      innerHTML: "",
      attrs,
      setAttribute(k, v) {
        attrs.set(k, String(v));
      },
      getAttribute(k) {
        return attrs.get(k) ?? null;
      },
      addEventListener(type, fn) {
        listeners.set(type, fn);
      },
      click() {
        const fn = listeners.get("click");
        if (fn) fn();
      },
    };
  };

  const elements = {
    status: makeEl(false),
    openBtn: makeEl(false),
    copyBtn: makeEl(false),
    codeBox: makeEl(true),
  };

  let replacedUrl = null;
  let copiedText = null;
  let clipboardPromise = null;

  const sandbox = {
    URLSearchParams,
    encodeURIComponent,
    document: {
      getElementById(id) {
        return elements[id] ?? null;
      },
    },
    window: {
      location: {
        search,
        hash,
        replace(url) {
          replacedUrl = url;
        },
      },
    },
    navigator: {
      clipboard: {
        writeText(text) {
          copiedText = text;
          clipboardPromise = Promise.resolve();
          return clipboardPromise;
        },
      },
    },
  };

  vm.runInNewContext(script, sandbox);
  return {
    elements,
    replacedUrl,
    getCopiedText: () => copiedText,
    flushClipboard: () => clipboardPromise ?? Promise.resolve(),
  };
}

for (const route of ROUTES) {
  test(`docs/${route}/index.html includes strict CSP and no-referrer meta headers`, () => {
    const { html } = loadPage(route);
    assert.match(html, /<meta name="referrer" content="no-referrer">/);
    assert.match(
      html,
      /<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; base-uri 'none'; form-action 'none'">/
    );
    assert.ok(
      html.includes(`href="competitivewords://${route}"`),
      `Expected fallback href for route ${route}`
    );
  });

  test(`docs/${route}/index.html redirects query data, exposes copy button, and trims whitespace`, async () => {
    const { script } = loadPage(route);
    const payload = `CW_${route.toUpperCase()}_123+abc/def=`;
    const result = runPageScript(script, {
      search: `?data=${encodeURIComponent(`  ${payload}  `)}`,
    });

    const expectedDeepLink = `competitivewords://${route}?data=${encodeURIComponent(payload)}`;
    assert.equal(result.replacedUrl, expectedDeepLink);
    assert.equal(result.elements.openBtn.getAttribute("href"), expectedDeepLink);
    assert.equal(result.elements.codeBox.hidden, false);
    assert.equal(result.elements.codeBox.textContent, payload);
    assert.equal(result.elements.codeBox.innerHTML, "");
    assert.equal(result.elements.copyBtn.hidden, false);

    result.elements.copyBtn.click();
    await result.flushClipboard();
    assert.equal(result.getCopiedText(), payload);
    assert.equal(result.elements.copyBtn.textContent, "Copied!");
  });

  test(`docs/${route}/index.html falls back to hash fragment #data=... when query is absent`, () => {
    const { script } = loadPage(route);
    const payload = `FRAG_${route}_99`;
    const result = runPageScript(script, {
      search: "",
      hash: `#data=${encodeURIComponent(payload)}`,
    });

    const expectedDeepLink = `competitivewords://${route}?data=${encodeURIComponent(payload)}`;
    assert.equal(result.replacedUrl, expectedDeepLink);
    assert.equal(result.elements.codeBox.textContent, payload);
    assert.equal(result.elements.codeBox.hidden, false);
  });

  test(`docs/${route}/index.html safely URL-encodes and text-escapes HTML/XSS characters`, () => {
    const { script } = loadPage(route);
    const xssPayload = `<img src=x onerror="alert(1)">`;
    const result = runPageScript(script, {
      search: `?data=${encodeURIComponent(xssPayload)}`,
    });

    assert.equal(
      result.replacedUrl,
      `competitivewords://${route}?data=${encodeURIComponent(xssPayload)}`
    );
    assert.equal(result.elements.codeBox.textContent, xssPayload);
    assert.equal(result.elements.codeBox.innerHTML, "");
  });

  test(`docs/${route}/index.html rejects missing, blank, and oversized (>32768) payloads`, () => {
    const { script } = loadPage(route);
    const cases = [
      { search: "", hash: "" },
      { search: "?data=%20%20%20", hash: "" },
      { search: `?data=${"A".repeat(32769)}`, hash: "" },
    ];

    for (const tc of cases) {
      const result = runPageScript(script, tc);
      assert.equal(result.replacedUrl, null);
      assert.equal(result.elements.codeBox.hidden, true);
      assert.equal(result.elements.copyBtn.hidden, true);
      assert.match(result.elements.status.textContent, /^No .+ data found in this link\.$/);
    }
  });
}
