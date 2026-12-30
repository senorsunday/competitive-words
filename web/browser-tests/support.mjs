// Starts everything a real-browser test needs on this machine: the built site, the Go relay and Chrome.
// Nothing here talks to the live site or the live relay.
import { spawn, execFileSync } from 'node:child_process';
import { createReadStream, existsSync, mkdirSync, mkdtempSync, rmSync, statSync } from 'node:fs';
import http from 'node:http';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright-core';

const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');

/** The site to test: the Gradle output, or the staged folder that Pages is about to publish. */
export const siteDir = path.resolve(
  process.env.CW_SITE_DIR || path.join(repoRoot, 'web/build/dist/wasmJs/productionExecutable')
);
export const screenshotDir = path.resolve(
  process.env.CW_SCREENSHOT_DIR || path.join(repoRoot, 'web/build/browser-test-screenshots')
);

/** GitHub Pages serves the site from this folder, so a link that assumes the domain root fails here too. */
const SITE_PATH = '/competitive-words/';

const CONTENT_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json',
  '.webmanifest': 'application/manifest+json',
  '.svg': 'image/svg+xml',
  '.wasm': 'application/wasm',
  '.ttf': 'font/ttf',
  '.lex': 'text/plain; charset=utf-8'
};

/** Also serves /before.html, a page to be on before the game, so a test can press Back all the way out. */
export async function startSite() {
  if (!existsSync(path.join(siteDir, 'index.html'))) {
    throw new Error(`No built site in ${siteDir}. Run ./gradlew :web:wasmJsBrowserDistribution first.`);
  }
  const server = http.createServer((req, res) => {
    const urlPath = decodeURIComponent(new URL(req.url, 'http://127.0.0.1').pathname);
    if (urlPath === '/before.html') {
      res.writeHead(200, { 'Content-Type': CONTENT_TYPES['.html'] });
      res.end('<!doctype html><title>Before the game</title>');
      return;
    }
    let file = path.join(siteDir, urlPath.slice(SITE_PATH.length));
    if (urlPath.endsWith('/')) file = path.join(file, 'index.html');
    const inside = urlPath.startsWith(SITE_PATH) && file.startsWith(siteDir + path.sep);
    if (!inside || !existsSync(file) || !statSync(file).isFile()) {
      res.writeHead(404);
      res.end();
      return;
    }
    res.writeHead(200, { 'Content-Type': CONTENT_TYPES[path.extname(file)] || 'application/octet-stream' });
    createReadStream(file).pipe(res);
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const origin = `http://127.0.0.1:${server.address().port}`;
  return {
    url: `${origin}${SITE_PATH}`,
    beforeUrl: `${origin}/before.html`,
    stop: () => {
      server.closeAllConnections();
      server.close();
    }
  };
}

async function freePort() {
  const probe = net.createServer();
  await new Promise((resolve) => probe.listen(0, '127.0.0.1', resolve));
  const { port } = probe.address();
  await new Promise((resolve) => probe.close(resolve));
  return port;
}

/** Builds and runs the relay from signaling-server/, as it is in this checkout. */
export async function startRelay() {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'cw-relay-'));
  const binary = path.join(dir, 'signaling-server');
  execFileSync('go', ['build', '-o', binary, '.'], { cwd: path.join(repoRoot, 'signaling-server'), stdio: 'inherit' });

  const port = await freePort();
  let log = '';
  const child = spawn(binary, { env: { PATH: process.env.PATH, PORT: String(port) } });
  child.stdout.on('data', (d) => { log += d; });
  child.stderr.on('data', (d) => { log += d; });
  const stop = () => {
    child.kill();
    rmSync(dir, { recursive: true, force: true });
  };

  for (let i = 0; i < 100; i++) {
    const up = await new Promise((resolve) => {
      const socket = net.connect(port, '127.0.0.1');
      socket.once('connect', () => { socket.destroy(); resolve(true); });
      socket.once('error', () => resolve(false));
    });
    if (up) return { url: `ws://127.0.0.1:${port}/ws`, log: () => log, stop };
    await new Promise((r) => setTimeout(r, 100));
  }
  stop();
  throw new Error(`The relay did not start:\n${log}`);
}

/** The Chrome installed on this machine, or the browser CW_CHROME_PATH points to. */
export async function launchChrome() {
  const executablePath = process.env.CW_CHROME_PATH;
  return chromium.launch({
    ...(executablePath ? { executablePath } : { channel: 'chrome' }),
    headless: !process.env.CW_HEADED,
    // Only this machine resolves, so a broken test can't reach the live relay or site.
    args: ['--host-resolver-rules=MAP * ~NOTFOUND , EXCLUDE 127.0.0.1']
  });
}

export async function saveScreenshot(page, name) {
  mkdirSync(screenshotDir, { recursive: true });
  await page.screenshot({ path: path.join(screenshotDir, `${name}.png`) }).catch(() => {});
}

/**
 * Gives each match started on this page the next seed: 1, 2, 3… Pass it to a context's addInitScript. With a
 * seed from the clock, about 1 deal in 100 has no word in it, and a test that plays a hint then fails.
 */
export function useFixedSeeds() {
  let seed = 0;
  window.addEventListener('cw-wasm-ready', ({ detail: engine }) => {
    const startMode = engine.startMode;
    engine.startMode = (config) => startMode(JSON.stringify({ ...JSON.parse(config), seed: ++seed }));
  });
}

/** Presses Hint and waits until the suggested word can be played. If none comes, the error says what the game said. */
export async function takeHint(page) {
  await page.locator('#btn-hint:not([disabled])').click();
  await page.locator('#btn-play:not([disabled])').waitFor().catch(async (err) => {
    const [said, rack, points] = await Promise.all(['#commentary-body', '#rack-row', '#preview-bar']
      .map(async (part) => (await page.locator(part).textContent()).replace(/\s+/g, ' ').trim()));
    throw new Error(`Nothing to play after Hint. The game said "${said}", rack ${rack}, "${points}"`, { cause: err });
  });
}
