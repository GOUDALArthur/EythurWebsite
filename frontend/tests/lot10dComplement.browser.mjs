// Lot 10D · §3 Complément ciblé (§3.1 défilement tactile CDP, §3.2 lecture 16v16 envoi & acceptation,
// §3.3 zoom persistant avant/après + changement de mode, §3.4 preuve du règlement après confirmation).
import { createServer } from 'vite';
import http from 'node:http';
import { createRequire } from 'node:module';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { extname, resolve } from 'node:path';
import assert from 'node:assert/strict';

const require = createRequire(import.meta.url);
const pwPath = process.env.PLAYWRIGHT_CORE_PATH || 'playwright-core';
const { chromium } = require(pwPath);

const MIME = {
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.svg': 'image/svg+xml',
};

const ktorPort = process.env.MARKET_KTOR_PORT;
assert.ok(ktorPort && /^[0-9]+$/.test(ktorPort), 'MARKET_KTOR_PORT required');

const stdinLines = readFileSync(0, 'utf8').trim().split(/\r?\n/).map((s) => s.trim());
const [tokenA, tokenB, tokenC, tokenD, idA, idB, idC, idD] = stdinLines;
assert.ok(tokenA && tokenB && tokenC && tokenD && idA && idB && idC && idD, '4 JWTs + 4 UUIDs required');

const outDir = process.env.MARKET_LOT10D_OUT_DIR
  ? resolve(process.env.MARKET_LOT10D_OUT_DIR)
  : resolve('../docs/marche/marche-lot-10d/tmp-10d');
const visDir = resolve(outDir, 'visuels', '10D');
const auditDir = resolve(outDir, 'audit');
mkdirSync(visDir, { recursive: true });
mkdirSync(auditDir, { recursive: true });

const assetsRoot = resolve('../backend-root/inazuma-tcg/src/main/resources/images/inz-tcg');

const httpLog = [];
const sseLog = [];
const visualsIndex = [];
const pageErrors = [];
const consoleErrors = [];
const uuidToAccount = new Map([[idA, 'A'], [idB, 'B'], [idC, 'C'], [idD, 'D']]);

function decodeJwtSub(authHeader) {
  if (!authHeader || !authHeader.startsWith('Bearer ')) return null;
  const parts = authHeader.slice(7).split('.');
  if (parts.length < 2) return null;
  try {
    return JSON.parse(Buffer.from(parts[1], 'base64url').toString('utf8')).sub || null;
  } catch {
    return null;
  }
}

const server = await createServer({
  server: { host: '127.0.0.1', port: 5497, strictPort: false, ws: false, hmr: false },
  define: {
    'import.meta.env.VITE_API_BASE_URL': JSON.stringify('/ktor/api'),
    'import.meta.env.VITE_BACKEND_URL': JSON.stringify(''),
  },
  plugins: [
    {
      name: 'lot10d-complement-proxy',
      configureServer(viteServer) {
        viteServer.middlewares.use((req, res, next) => {
          const urlStr = req.url || '';
          if (urlStr.startsWith('/images/inz-tcg/')) {
            const rel = decodeURIComponent(urlStr.split('?')[0].replace(/^\/images\/inz-tcg\//, ''));
            const full = resolve(assetsRoot, rel);
            if (full.startsWith(assetsRoot) && existsSync(full)) {
              res.writeHead(200, { 'Content-Type': MIME[extname(full).toLowerCase()] || 'application/octet-stream' });
              res.end(readFileSync(full));
              return;
            }
            res.writeHead(404);
            res.end('Not found');
            return;
          }
          if (!urlStr.startsWith('/ktor/api/')) return next();
          const targetPath = urlStr.replace(/^\/ktor/, '');
          const sub = decodeJwtSub(req.headers.authorization);
          const session = uuidToAccount.get(sub) || 'ANON';
          const isSse = targetPath.startsWith('/api/inazuma/market/events');
          const startedAt = new Date().toISOString();
          const t0 = Date.now();
          const reqChunks = [];
          req.on('data', (c) => reqChunks.push(c));
          req.on('end', () => {
            const reqBodyBuf = Buffer.concat(reqChunks);
            let reqJson = null;
            if (reqBodyBuf.length) {
              try { reqJson = JSON.parse(reqBodyBuf.toString('utf8')); } catch {}
            }
            const upstream = http.request(
              {
                hostname: '127.0.0.1',
                port: Number(ktorPort),
                path: targetPath,
                method: req.method,
                headers: { ...req.headers, host: `127.0.0.1:${ktorPort}` },
              },
              (upRes) => {
                res.writeHead(upRes.statusCode || 502, upRes.headers);
                if (typeof res.flushHeaders === 'function') res.flushHeaders();
                if (isSse) {
                  let buf = '';
                  upRes.on('data', (chunk) => {
                    res.write(chunk);
                    buf += chunk.toString('utf8').replace(/\r\n/g, '\n');
                    let idx;
                    while ((idx = buf.indexOf('\n\n')) !== -1) {
                      const raw = buf.slice(0, idx);
                      buf = buf.slice(idx + 2);
                      let ev = 'message';
                      const dataLines = [];
                      for (const line of raw.split('\n')) {
                        if (line.startsWith('event:')) ev = line.slice(6).trim();
                        else if (line.startsWith('data:')) dataLines.push(line.slice(5).trim());
                      }
                      if (dataLines.length) {
                        let parsed = null;
                        try { parsed = JSON.parse(dataLines.join('\n')); } catch {}
                        sseLog.push({ ts: new Date().toISOString(), session, event: ev, data: parsed });
                      }
                    }
                  });
                  upRes.on('end', () => res.end());
                } else {
                  const chunks = [];
                  upRes.on('data', (c) => { chunks.push(c); res.write(c); });
                  upRes.on('end', () => {
                    res.end();
                    const txt = Buffer.concat(chunks).toString('utf8');
                    let resJson = null;
                    try { resJson = txt ? JSON.parse(txt) : null; } catch {}
                    httpLog.push({
                      seq: httpLog.length + 1,
                      ts: startedAt,
                      durationMs: Date.now() - t0,
                      session,
                      method: req.method,
                      path: targetPath
                        .replace(idA, '{A}').replace(idB, '{B}')
                        .replace(idC, '{C}').replace(idD, '{D}'),
                      status: upRes.statusCode,
                      reqSummary: reqJson ? {
                        keys: Object.keys(reqJson),
                        version: reqJson.version,
                        offerVersion: reqJson.offerVersion,
                        cardsCount: Array.isArray(reqJson.cards) ? reqJson.cards.length : undefined,
                      } : undefined,
                      resBody: targetPath.includes('/offers') || targetPath.includes('/notices/ack') || targetPath.includes('/operations')
                        ? resJson
                        : undefined,
                    });
                  });
                }
              },
            );
            upstream.on('error', () => {
              if (!res.headersSent) res.writeHead(502);
              res.end();
            });
            res.on('close', () => {
              if (!res.writableEnded) upstream.destroy();
            });
            if (reqBodyBuf.length) upstream.write(reqBodyBuf);
            upstream.end();
          });
        });
      },
    },
    {
      name: 'lot10d-supabase-stub',
      enforce: 'pre',
      load(id) {
        if (id.endsWith('/lib/api/supabase.ts')) {
          return `
const listeners = new Set();
export const supabase = {
  auth: {
    async getSession() {
      const s = window.__testAuthSession || null;
      return { data: { session: s }, error: null };
    },
    onAuthStateChange(cb) {
      listeners.add(cb);
      return { data: { subscription: { unsubscribe() { listeners.delete(cb); } } } };
    },
    async signOut() {
      window.__testAuthSession = null;
      for (const cb of listeners) cb('SIGNED_OUT', null);
      return { error: null };
    },
  },
};
`;
        }
      },
    },
  ],
});

await server.listen();
const vitePort = server.httpServer.address().port;
const origin = `http://127.0.0.1:${vitePort}`;

const browser = await chromium.launch({
  channel: 'chrome',
  args: [
    '--disable-background-networking',
    '--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1',
    '--no-proxy-server',
  ],
});

async function getDbSnapshot() {
  const res = await fetch(`http://127.0.0.1:${ktorPort}/test-control/db-snapshot`);
  assert.equal(res.status, 200, 'db-snapshot failed');
  return res.json();
}

async function createContext(label, userId, token, opts = {}) {
  const ctx = await browser.newContext({
    viewport: opts.viewport || { width: 1440, height: 900 },
    hasTouch: opts.hasTouch ?? false,
    isMobile: opts.isMobile ?? false,
    reducedMotion: 'reduce',
  });
  await ctx.addInitScript(({ uid, jwt }) => {
    window.__testAuthSession = {
      access_token: jwt,
      user: { id: uid, email: `${uid}@synthetic.local` },
    };
  }, { uid: userId, jwt: token });
  const page = await ctx.newPage();
  page.setDefaultTimeout(15000);
  page.on('pageerror', (e) => pageErrors.push({ session: label, message: e.message }));
  page.on('console', (m) => {
    if (m.type() === 'error') {
      const t = m.text();
      if (t.includes('[vite]') || t.includes(`ws://127.0.0.1:${vitePort}`)) return;
      consoleErrors.push({ session: label, message: t });
    }
  });
  const cdp = await ctx.newCDPSession(page);
  return { ctx, page, cdp, label };
}

async function capture(page, name, meta) {
  const vp = page.viewportSize() || { width: 1440, height: 900 };
  const file = `${name}-${vp.width}x${vp.height}.png`;
  await page.screenshot({ path: resolve(visDir, file) });
  visualsIndex.push({ file: `10D/${file}`, viewport: `${vp.width}x${vp.height}`, ...meta });
  return file;
}

// =========================================================================
// REAL CDP TOUCH HELPERS (ZERO scrollTop, ZERO scrollIntoViewIfNeeded, ZERO synthetic DOM events!)
// =========================================================================
async function cdpTouchDrag(cdp, page, x, startY, endY, steps = 14) {
  const rx = Math.round(x);
  const sy = Math.round(startY);
  const ey = Math.round(endY);
  await cdp.send('Input.dispatchTouchEvent', {
    type: 'touchStart',
    touchPoints: [{ x: rx, y: sy, id: 1, radiusX: 6, radiusY: 6, force: 1 }],
  });
  await page.waitForTimeout(20);
  for (let i = 1; i <= steps; i++) {
    const ny = Math.round(sy + ((ey - sy) * i) / steps);
    await cdp.send('Input.dispatchTouchEvent', {
      type: 'touchMove',
      touchPoints: [{ x: rx, y: ny, id: 1, radiusX: 6, radiusY: 6, force: 1 }],
    });
    await page.waitForTimeout(16);
  }
  await cdp.send('Input.dispatchTouchEvent', {
    type: 'touchEnd',
    touchPoints: [],
  });
  await page.waitForTimeout(260);
}

async function cdpTouchTap(cdp, page, x, y) {
  const rx = Math.round(x);
  const ry = Math.round(y);
  await cdp.send('Input.dispatchTouchEvent', {
    type: 'touchStart',
    touchPoints: [{ x: rx, y: ry, id: 1, radiusX: 6, radiusY: 6, force: 1 }],
  });
  await page.waitForTimeout(40);
  await cdp.send('Input.dispatchTouchEvent', {
    type: 'touchEnd',
    touchPoints: [],
  });
  await page.waitForTimeout(180);
}

/**
 * Measures element visibility against BOTH viewport AND all scrolling/clipping ancestors,
 * plus elementFromPoint hit-testing at the visible center (proves absence of occlusion!).
 */
async function measureIntersectionAndHit(page, selector, nth = 0) {
  return page.evaluate(({ sel, idx }) => {
    const list = document.querySelectorAll(sel);
    const el = list[idx];
    if (!el) return { found: false, count: list.length };
    const r = el.getBoundingClientRect();
    let visLeft = Math.max(0, r.left);
    let visTop = Math.max(0, r.top);
    let visRight = Math.min(window.innerWidth, r.right);
    let visBottom = Math.min(window.innerHeight, r.bottom);
    const scrollAncestors = [];
    let cur = el.parentElement;
    while (cur && cur !== document.documentElement) {
      const cs = getComputedStyle(cur);
      const clipsX = cs.overflowX !== 'visible';
      const clipsY = cs.overflowY !== 'visible';
      if (clipsX || clipsY) {
        const cr = cur.getBoundingClientRect();
        if (clipsX) {
          visLeft = Math.max(visLeft, cr.left);
          visRight = Math.min(visRight, cr.right);
        }
        if (clipsY) {
          visTop = Math.max(visTop, cr.top);
          visBottom = Math.min(visBottom, cr.bottom);
        }
        if (cur.scrollHeight > cur.clientHeight + 1 || cur.scrollWidth > cur.clientWidth + 1) {
          scrollAncestors.push({
            tag: cur.tagName,
            testid: cur.getAttribute('data-testid') || null,
            scrollTop: Math.round(cur.scrollTop),
            scrollHeight: Math.round(cur.scrollHeight),
            clientHeight: Math.round(cur.clientHeight),
          });
        }
      }
      cur = cur.parentElement;
    }
    const visW = Math.max(0, visRight - visLeft);
    const visH = Math.max(0, visBottom - visTop);
    const area = Math.max(1, r.width * r.height);
    const visibleRatio = Number(((visW * visH) / area).toFixed(3));
    const hitX = Math.round(visLeft + visW / 2);
    const hitY = Math.round(visTop + visH / 2);
    let hitMatches = false;
    let hitDesc = null;
    if (visW >= 4 && visH >= 4) {
      const hit = document.elementFromPoint(hitX, hitY);
      if (hit) {
        hitMatches = el === hit || el.contains(hit) || hit.contains(el);
        hitDesc = `${hit.tagName}${hit.getAttribute('data-testid') ? `[${hit.getAttribute('data-testid')}]` : ''}.${(hit.className?.toString?.() || '').slice(0, 40)}`;
      }
    }
    return {
      found: true,
      count: list.length,
      text: el.textContent?.replace(/\s+/g, ' ').trim().slice(0, 80) || '',
      rect: { left: Math.round(r.left), top: Math.round(r.top), right: Math.round(r.right), bottom: Math.round(r.bottom), width: Math.round(r.width), height: Math.round(r.height) },
      visibleRect: { left: Math.round(visLeft), top: Math.round(visTop), right: Math.round(visRight), bottom: Math.round(visBottom), width: Math.round(visW), height: Math.round(visH) },
      visibleRatio,
      hitPoint: { x: hitX, y: hitY },
      hitMatches,
      hitDesc,
      scrollAncestors,
    };
  }, { sel: selector, idx: nth });
}

/**
 * Scrolls a target element into full unoccluded view using ONLY real CDP touch drags
 * inside the given container (never scrollTop, never scrollIntoViewIfNeeded).
 */
async function touchDragUntilVisible(cdp, page, targetSel, targetNth, dragContainerSel, maxDrags = 12) {
  const steps = [];
  for (let i = 0; i < maxDrags; i++) {
    const m = await measureIntersectionAndHit(page, targetSel, targetNth);
    steps.push({ iter: i, rectTop: m.rect?.top, rectBottom: m.rect?.bottom, visibleRatio: m.visibleRatio, hitMatches: m.hitMatches, scrollAncestors: m.scrollAncestors });
    if (m.found && m.visibleRatio >= 0.95 && m.hitMatches) {
      return { reached: true, final: m, steps };
    }
    const cBox = await page.evaluate((sel) => {
      const el = document.querySelector(sel);
      if (!el) return null;
      const r = el.getBoundingClientRect();
      const top = Math.max(0, r.top);
      const bottom = Math.min(window.innerHeight, r.bottom);
      const left = Math.max(0, r.left);
      const right = Math.min(window.innerWidth, r.right);
      return { left, right, top, bottom, cx: (left + right) / 2, h: bottom - top };
    }, dragContainerSel);
    assert.ok(cBox && cBox.h > 60, `Drag container ${dragContainerSel} not visible enough: ${JSON.stringify(cBox)}`);
    // Decide drag direction: if target is below container visible rect, swipe finger UP; if above, swipe DOWN
    const dir = (m.rect && m.rect.top < cBox.top) ? 'down' : 'up';
    const startY = dir === 'up' ? cBox.top + cBox.h * 0.78 : cBox.top + cBox.h * 0.22;
    const endY = dir === 'up' ? cBox.top + cBox.h * 0.18 : cBox.top + cBox.h * 0.82;
    await cdpTouchDrag(cdp, page, cBox.cx, startY, endY, 14);
  }
  const final = await measureIntersectionAndHit(page, targetSel, targetNth);
  return { reached: final.found && final.visibleRatio >= 0.95 && final.hitMatches, final, steps };
}

/**
 * Scrolls a container via real mouse wheel until the target element reaches full visibility & unoccluded hit test.
 */
async function mouseWheelUntilVisible(page, targetSel, targetNth, scrollContainerSel, maxWheels = 14) {
  const steps = [];
  const cBox = await page.evaluate((sel) => {
    const el = document.querySelector(sel);
    if (!el) return null;
    const r = el.getBoundingClientRect();
    return { cx: r.left + r.width / 2, cy: r.top + r.height / 2, scrollHeight: el.scrollHeight, clientHeight: el.clientHeight };
  }, scrollContainerSel);
  assert.ok(cBox, `Scroll container ${scrollContainerSel} missing`);
  await page.mouse.move(cBox.cx, cBox.cy);
  for (let i = 0; i < maxWheels; i++) {
    const m = await measureIntersectionAndHit(page, targetSel, targetNth);
    steps.push({ iter: i, visibleRatio: m.visibleRatio, hitMatches: m.hitMatches, scrollAncestors: m.scrollAncestors });
    if (m.found && m.visibleRatio >= 0.95 && m.hitMatches) {
      return { reached: true, final: m, steps };
    }
    await page.mouse.wheel(0, 220);
    await page.waitForTimeout(100);
  }
  const final = await measureIntersectionAndHit(page, targetSel, targetNth);
  return { reached: final.found && final.visibleRatio >= 0.95 && final.hitMatches, final, steps };
}

const report = {
  pass: process.env.MARKET_10A_PASS || 'run',
  s31_touchScrollCdp: {},
  s32_lotComparison16v16: {},
  s33_stickyZoom: {},
  s34_actionSettlement: {},
  failures: [],
};

const strictMode = process.env.MARKET_10D_COLLECT_ALL !== '1';
function check(name, cond, detail) {
  if (!cond) {
    report.failures.push({ name, detail });
    if (strictMode) assert.fail(`[${name}] ${detail}`);
  }
}

const deskA = await createContext('A-desk', idA, tokenA, { viewport: { width: 1440, height: 900 }, hasTouch: false, isMobile: false });
const deskB = await createContext('B-desk', idB, tokenB, { viewport: { width: 1440, height: 900 }, hasTouch: false, isMobile: false });
const touchB = await createContext('B-touch', idB, tokenB, { viewport: { width: 375, height: 812 }, hasTouch: true, isMobile: true });
const touchA = await createContext('A-touch', idA, tokenA, { viewport: { width: 375, height: 812 }, hasTouch: true, isMobile: true });
const hybridB = await createContext('B-hybrid', idB, tokenB, { viewport: { width: 1440, height: 900 }, hasTouch: true, isMobile: false });

try {
  // =========================================================================
  // PART 1 · §3.2 OFFER SUBMISSION 16 vs 16 (375px CDP TOUCH + DESKTOP MOUSE)
  // =========================================================================
  // A prepares 16-card offer (15x model 102 + 1x model 110 "Offre Carte 16e") on B's 16-card Trade Ad 1
  const select16CardsInOfferEditor = async (page) => {
    await page.locator('[data-testid="trade-offer-toggle-btn"]').click();
    await page.locator('[data-testid="trade-offer-editor"]').waitFor({ state: 'visible' });
    // Add 15 copies of model 102
    await page.locator('[data-testid="offer-add-card-btn"]').click();
    await page.locator('dialog[open] .card-frame', { hasText: /Tornade de Feu/i }).first().click();
    await page.locator('[data-testid="offer-copy-dialog"] table tbody tr').first().waitFor({ state: 'visible' });
    await page.waitForFunction(() => !document.querySelector('[data-testid="offer-copies-checking"]'), { timeout: 8000 });
    const rows = page.locator('[data-testid="offer-copy-dialog"] table tbody tr[aria-disabled="false"]');
    const rowCount = await rows.count();
    assert.equal(rowCount, 15, `Expected 15 available copies of model 102 for A, got ${rowCount}`);
    for (let i = 0; i < 15; i++) {
      await rows.nth(i).click();
    }
    await page.locator('[data-testid="offer-copy-dialog-done"]').click();
    // Add 16th card: single copy of model 110 ("Offre Carte 16e") -> auto-selected!
    await page.locator('[data-testid="offer-add-card-btn"]').click();
    await page.locator('dialog[open] .card-frame', { hasText: /Offre Carte 16e/i }).first().click();
    await page.waitForFunction(() => document.querySelector('[data-testid="offer-editor-counter"]')?.textContent?.trim() === '16/16', { timeout: 8000 });
    await page.waitForFunction(() => {
      const btn = document.querySelector('[data-testid="offer-submit-btn"]');
      return btn && !btn.disabled;
    }, { timeout: 8000 });
  };

  // 1A) Offer Submission 16 vs 16 at 375x812 with real CDP touch drags
  await touchA.page.goto(`${origin}/inazuma/market`, { waitUntil: 'domcontentloaded' });
  await touchA.page.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });
  await touchA.page.locator('[data-ad-id="1"]').click();
  await touchA.page.locator('[data-testid="trade-detail-content"]').waitFor({ state: 'visible' });
  await select16CardsInOfferEditor(touchA.page);
  const offerPostsBefore375 = httpLog.filter((h) => h.session === 'A' && h.method === 'POST' && h.path === '/api/inazuma/market/trades/1/offers').length;
  await touchA.page.locator('[data-testid="offer-submit-btn"]').click();
  await touchA.page.locator('[data-testid="trade-lot-comparison"]').waitFor({ state: 'visible' });

  // Measure stacked layout at 375px + CDP drag inside "Vous cédez" to reach 16th card ("Offre Carte 16e")
  const sendGiven375 = await touchDragUntilVisible(
    touchA.cdp, touchA.page,
    '[data-testid="trade-comparison-given"] .market-card-thumb--mini', 15,
    '[data-testid="trade-comparison-given"] .overflow-y-auto',
  );
  assert.equal(sendGiven375.reached, true, `Offer send 375px given 16th card not reached via CDP touch: ${JSON.stringify(sendGiven375)}`);
  assert.ok(sendGiven375.final.text.includes('Offre Carte 16e'), `Wrong 16th given card: ${sendGiven375.final.text}`);
  await capture(touchA.page, 'D02-offer-send-16v16-375-given', { bloc: '10D-§3.2', step: 'Envoi offre 16v16 tactile 375px : 16e carte cédée atteinte par glissement CDP', role: 'A', mode: 'tactile émulé CDP' });

  // Drag dialog down so "Vous recevez" is in viewport, then drag inside "Vous recevez" to reach 16th card ("Modele Cache 16e")
  await touchDragUntilVisible(
    touchA.cdp, touchA.page,
    '[data-testid="trade-comparison-received"] h3', 0,
    'dialog[open]',
  );
  const sendReceived375 = await touchDragUntilVisible(
    touchA.cdp, touchA.page,
    '[data-testid="trade-comparison-received"] .market-card-thumb--mini', 15,
    '[data-testid="trade-comparison-received"] .overflow-y-auto',
  );
  assert.equal(sendReceived375.reached, true, `Offer send 375px received 16th card not reached via CDP touch: ${JSON.stringify(sendReceived375)}`);
  assert.ok(sendReceived375.final.text.includes('Modele Cache 16e'), `Wrong 16th received card: ${sendReceived375.final.text}`);

  // Drag dialog down to confirm & cancel buttons and verify unoccluded hit
  const sendConfirmBtn375 = await touchDragUntilVisible(touchA.cdp, touchA.page, '[data-testid="confirm-dialog-confirm"]', 0, 'dialog[open]');
  const sendCancelBtn375 = await measureIntersectionAndHit(touchA.page, '[data-testid="confirm-dialog-cancel"]', 0);
  assert.equal(sendConfirmBtn375.reached, true, `Offer send 375px confirm button not reachable: ${JSON.stringify(sendConfirmBtn375)}`);
  assert.equal(sendCancelBtn375.hitMatches, true, `Offer send 375px cancel button occluded: ${JSON.stringify(sendCancelBtn375)}`);
  await capture(touchA.page, 'D02-offer-send-16v16-375-received-actions', { bloc: '10D-§3.2', step: 'Envoi offre 16v16 tactile 375px : 16e carte reçue et commandes visibles', role: 'A', mode: 'tactile émulé CDP' });

  // Abandon via real CDP touch tap on Cancel -> ZERO offer POST!
  await cdpTouchTap(touchA.cdp, touchA.page, sendCancelBtn375.hitPoint.x, sendCancelBtn375.hitPoint.y);
  await touchA.page.locator('[data-testid="trade-lot-comparison"]').waitFor({ state: 'detached' });
  const offerPostsAfter375Abandon = httpLog.filter((h) => h.session === 'A' && h.method === 'POST' && h.path === '/api/inazuma/market/trades/1/offers').length;
  assert.equal(offerPostsAfter375Abandon, offerPostsBefore375, 'Abandoning offer send at 375px must produce ZERO POST /offers');

  // 1B) Offer Submission 16 vs 16 on Desktop (1440x900) with real mouse wheel + abandon + real confirm!
  await deskA.page.goto(`${origin}/inazuma/market`, { waitUntil: 'domcontentloaded' });
  await deskA.page.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });
  await deskA.page.locator('[data-ad-id="1"]').click();
  await deskA.page.locator('[data-testid="trade-detail-content"]').waitFor({ state: 'visible' });
  await select16CardsInOfferEditor(deskA.page);
  await deskA.page.locator('[data-testid="offer-submit-btn"]').click();
  await deskA.page.locator('[data-testid="trade-lot-comparison"]').waitFor({ state: 'visible' });

  const deskSendLayout = await deskA.page.evaluate(() => {
    const g = document.querySelector('[data-testid="trade-comparison-given"]').getBoundingClientRect();
    const r = document.querySelector('[data-testid="trade-comparison-received"]').getBoundingClientRect();
    return { layout: r.left >= g.right - 2 ? 'side-by-side' : 'stacked-vertical', givenRect: g, receivedRect: r };
  });
  assert.equal(deskSendLayout.layout, 'side-by-side', 'Desktop 16v16 offer send must stay side-by-side');

  const deskSendGiven = await mouseWheelUntilVisible(
    deskA.page,
    '[data-testid="trade-comparison-given"] .market-card-thumb--mini', 15,
    '[data-testid="trade-comparison-given"] .overflow-y-auto',
  );
  const deskSendReceived = await mouseWheelUntilVisible(
    deskA.page,
    '[data-testid="trade-comparison-received"] .market-card-thumb--mini', 15,
    '[data-testid="trade-comparison-received"] .overflow-y-auto',
  );
  const deskSendConfirm = await measureIntersectionAndHit(deskA.page, '[data-testid="confirm-dialog-confirm"]', 0);
  const deskSendCancel = await measureIntersectionAndHit(deskA.page, '[data-testid="confirm-dialog-cancel"]', 0);
  assert.equal(deskSendGiven.reached, true, `Desktop send given 16th card failed: ${JSON.stringify(deskSendGiven)}`);
  assert.ok(deskSendGiven.final.text.includes('Offre Carte 16e'));
  assert.equal(deskSendReceived.reached, true, `Desktop send received 16th card failed: ${JSON.stringify(deskSendReceived)}`);
  assert.ok(deskSendReceived.final.text.includes('Modele Cache 16e'));
  assert.equal(deskSendConfirm.hitMatches, true);
  assert.equal(deskSendCancel.hitMatches, true);
  await capture(deskA.page, 'D01-offer-send-16v16-desktop', { bloc: '10D-§3.2', step: 'Envoi offre 16v16 bureau souris : deux 16es cartes et boutons visibles côte à côte', role: 'A', mode: 'souris' });

  // Abandon then re-open & confirm real offer submission!
  await deskA.page.mouse.click(deskSendCancel.hitPoint.x, deskSendCancel.hitPoint.y);
  await deskA.page.locator('[data-testid="trade-lot-comparison"]').waitFor({ state: 'detached' });
  assert.equal(httpLog.filter((h) => h.session === 'A' && h.method === 'POST' && h.path === '/api/inazuma/market/trades/1/offers').length, offerPostsBefore375, 'Desktop abandon must send ZERO POST /offers');

  await deskA.page.locator('[data-testid="offer-submit-btn"]').click();
  await deskA.page.locator('[data-testid="trade-lot-comparison"]').waitFor({ state: 'visible' });
  const confirmPt = await measureIntersectionAndHit(deskA.page, '[data-testid="confirm-dialog-confirm"]', 0);
  await deskA.page.mouse.click(confirmPt.hitPoint.x, confirmPt.hitPoint.y);
  await deskA.page.locator('[data-testid="trade-offer-editor"]').waitFor({ state: 'detached', timeout: 8000 });
  const createOfferPosts = httpLog.filter((h) => h.session === 'A' && h.method === 'POST' && h.path === '/api/inazuma/market/trades/1/offers');
  assert.equal(createOfferPosts.length, 1, `Expected exactly 1 POST /trades/1/offers, got ${createOfferPosts.length}`);
  assert.equal(createOfferPosts[0].status, 200);
  assert.deepEqual(createOfferPosts[0].resBody, { ok: true });

  report.s32_lotComparison16v16.offerSend = {
    mobile375: {
      given16: { reached: sendGiven375.reached, visibleRatio: sendGiven375.final.visibleRatio, hitMatches: sendGiven375.final.hitMatches, text: sendGiven375.final.text, drags: sendGiven375.steps.length - 1 },
      received16: { reached: sendReceived375.reached, visibleRatio: sendReceived375.final.visibleRatio, hitMatches: sendReceived375.final.hitMatches, text: sendReceived375.final.text, drags: sendReceived375.steps.length - 1 },
      confirmBtn: { visibleRatio: sendConfirmBtn375.final.visibleRatio, hitMatches: sendConfirmBtn375.final.hitMatches },
      cancelBtn: { visibleRatio: sendCancelBtn375.visibleRatio, hitMatches: sendCancelBtn375.hitMatches },
      abandonPostDelta: 0,
    },
    desktop1440: {
      layout: deskSendLayout.layout,
      given16: { reached: deskSendGiven.reached, visibleRatio: deskSendGiven.final.visibleRatio, hitMatches: deskSendGiven.final.hitMatches, text: deskSendGiven.final.text },
      received16: { reached: deskSendReceived.reached, visibleRatio: deskSendReceived.final.visibleRatio, hitMatches: deskSendReceived.final.hitMatches, text: deskSendReceived.final.text },
      confirmBtn: { visibleRatio: deskSendConfirm.visibleRatio, hitMatches: deskSendConfirm.hitMatches },
      createOfferHttp: createOfferPosts[0],
    },
  };

  // =========================================================================
  // PART 2 · §3.2 ACCEPTANCE 16 vs 16 ON DESKTOP (MOUSE WHEEL + ABANDON)
  // =========================================================================
  await deskB.page.goto(`${origin}/inazuma/market`, { waitUntil: 'domcontentloaded' });
  await deskB.page.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });
  await deskB.page.locator('[data-ad-id="2"]').click();
  await deskB.page.locator('[data-testid="trade-detail-content"]').waitFor({ state: 'visible' });

  // Verify pure desktop pointer hover zoom on Trade Ad 2 card #0 (before & after fix must remain intact!)
  const deskCard0Box = await deskB.page.locator('[data-testid="trade-lot-card-0"]').boundingBox();
  await deskB.page.mouse.move(deskCard0Box.x + deskCard0Box.width / 2, deskCard0Box.y + deskCard0Box.height / 2);
  await deskB.page.waitForTimeout(380);
  const deskPointerHover = await deskB.page.evaluate(() => {
    const frame = document.querySelector('[data-testid="trade-lot-card-0"] .card-frame');
    const st = frame ? getComputedStyle(frame) : null;
    return {
      hasHoverZoomClass: Boolean(frame?.classList.contains('hover-zoom')),
      scale: st?.scale || null,
      translate: st?.translate || null,
    };
  });
  await deskB.page.mouse.move(4, 4);
  assert.equal(deskPointerHover.hasHoverZoomClass, true, 'Desktop pointer hover-zoom class must stay enabled');
  assert.equal(deskPointerHover.scale, '1.6', `Desktop pointer hover zoom scale must be 1.6, got ${JSON.stringify(deskPointerHover)}`);
  report.s33_stickyZoom.desktopPointerHover = deskPointerHover;

  // Open 16-card VALIDATED offer from D on Ad 2 -> Accept confirmation (Desktop mouse wheel + abandon!)
  const offer16Id = await deskB.page.evaluate(() => {
    const pill = document.querySelector('[data-testid="trade-section-VALIDATED"] [data-testid^="offer-hidden-count-"]');
    return pill?.getAttribute('data-testid')?.replace('offer-hidden-count-', '') || null;
  });
  assert.ok(offer16Id, 'Expected 16-card VALIDATED offer from D on Trade Ad 2');
  await deskB.page.locator(`[data-testid="offer-touch-toggle-${offer16Id}"]`).click();
  await deskB.page.locator(`[data-testid="offer-action-accept-${offer16Id}"]`).click();
  await deskB.page.locator('[data-testid="trade-lot-comparison"]').waitFor({ state: 'visible' });

  const deskAcceptLayout = await deskB.page.evaluate(() => {
    const g = document.querySelector('[data-testid="trade-comparison-given"]').getBoundingClientRect();
    const r = document.querySelector('[data-testid="trade-comparison-received"]').getBoundingClientRect();
    return { layout: r.left >= g.right - 2 ? 'side-by-side' : 'stacked-vertical' };
  });
  assert.equal(deskAcceptLayout.layout, 'side-by-side', 'Desktop acceptance 16v16 must be side-by-side');

  const deskAcceptGiven = await mouseWheelUntilVisible(
    deskB.page,
    '[data-testid="trade-comparison-given"] .market-card-thumb--mini', 15,
    '[data-testid="trade-comparison-given"] .overflow-y-auto',
  );
  const deskAcceptReceived = await mouseWheelUntilVisible(
    deskB.page,
    '[data-testid="trade-comparison-received"] .market-card-thumb--mini', 15,
    '[data-testid="trade-comparison-received"] .overflow-y-auto',
  );
  const deskAcceptConfirm = await measureIntersectionAndHit(deskB.page, '[data-testid="confirm-dialog-confirm"]', 0);
  const deskAcceptCancel = await measureIntersectionAndHit(deskB.page, '[data-testid="confirm-dialog-cancel"]', 0);
  assert.equal(deskAcceptGiven.reached, true, `Desktop accept given 16th card failed: ${JSON.stringify(deskAcceptGiven)}`);
  assert.ok(deskAcceptGiven.final.text.includes('Modele Cache 16e'), `Wrong seller given 16th card: ${deskAcceptGiven.final.text}`);
  assert.equal(deskAcceptReceived.reached, true, `Desktop accept received 16th card failed: ${JSON.stringify(deskAcceptReceived)}`);
  assert.ok(deskAcceptReceived.final.text.includes('Offre Carte 16e'), `Wrong offerer received 16th card: ${deskAcceptReceived.final.text}`);
  assert.equal(deskAcceptConfirm.hitMatches, true);
  assert.equal(deskAcceptCancel.hitMatches, true);
  await capture(deskB.page, 'D05-accept-16v16-desktop', { bloc: '10D-§3.2', step: 'Acceptation 16v16 bureau souris : deux 16es cartes et boutons visibles côte à côte', role: 'B', mode: 'souris' });

  // Abandon on desktop -> ZERO accept POST and DB intact
  await deskB.page.mouse.click(deskAcceptCancel.hitPoint.x, deskAcceptCancel.hitPoint.y);
  await deskB.page.locator('[data-testid="trade-lot-comparison"]').waitFor({ state: 'detached' });
  await deskB.page.locator('[data-testid="close-detail"]').click();

  // =========================================================================
  // PART 3 · §3.1 REAL CDP TOUCH SCROLL & TAP + §3.3 STICKY ZOOM C4-07 + §3.4 ACTION RESULT
  // =========================================================================
  const dbBeforeTouch = await getDbSnapshot();
  const httpIdxBeforeTouch = httpLog.length;

  // 3A) Start at /inazuma/home (375x812 touch): verify MainHeader +331px preserved without masking, tap Market button via CDP!
  await touchB.page.goto(`${origin}/inazuma/home`, { waitUntil: 'domcontentloaded' });
  await touchB.page.locator('[data-testid="home-market-button"]').waitFor({ state: 'visible' });
  const homeAudit375 = await touchB.page.evaluate(() => ({
    deviceViewportWidth: 375,
    layoutViewportWidth: window.innerWidth,
    docScrollWidth: document.documentElement.scrollWidth,
    headerScrollWidth: document.querySelector('header')?.scrollWidth ?? null,
    headerOverflowBeyond375Px: (document.querySelector('header')?.scrollWidth ?? 0) - 375,
    homeBotRight: Math.round(document.querySelector('#bot-div')?.getBoundingClientRect().right ?? 0),
  }));
  const homeBtnHit = await measureIntersectionAndHit(touchB.page, '[data-testid="home-market-button"]', 0);
  assert.equal(homeBtnHit.hitMatches, true, `Home Market button occluded at 375px: ${JSON.stringify(homeBtnHit)}`);
  assert.ok(homeAudit375.headerOverflowBeyond375Px >= 300, `MainHeader +331px global overflow must NOT be masked: ${JSON.stringify(homeAudit375)}`);
  report.s33_stickyZoom.homeOverflowPreserved = homeAudit375;

  // Real CDP tap on Home Market button
  await cdpTouchTap(touchB.cdp, touchB.page, homeBtnHit.hitPoint.x, homeBtnHit.hitPoint.y);
  await touchB.page.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });
  assert.ok(touchB.page.url().includes('/inazuma/market'));

  // Scroll via CDP touch drag to Ad 2 if needed, then tap Ad 2 via CDP coordinates!
  // The first tap during kinetic scrolling stops the fling without producing a click.
  await touchB.page.evaluate(() => {
    window.adListScrolling = false;
    document.addEventListener('scroll', () => { window.adListScrolling = true; });
    document.addEventListener('scrollend', () => { window.adListScrolling = false; });
  });
  const waitForAdList = () => touchB.page.waitForFunction(() => !window.adListScrolling);
  const ad2Visible = await touchDragUntilVisible(touchB.cdp, touchB.page, '[data-ad-id="2"]', 0, 'body', 8).catch(async () => {
    const m = await measureIntersectionAndHit(touchB.page, '[data-ad-id="2"]', 0);
    return { reached: m.visibleRatio >= 0.5 && m.hitMatches, final: m, steps: [] };
  });
  await waitForAdList();
  let ad2Hit = await measureIntersectionAndHit(touchB.page, '[data-ad-id="2"]', 0);
  for (let i = 0; i < 6 && !(ad2Hit.visibleRatio >= 0.5 && ad2Hit.hitMatches); i++) {
    await cdpTouchDrag(touchB.cdp, touchB.page, 187, 650, 220, 12);
    await waitForAdList();
    ad2Hit = await measureIntersectionAndHit(touchB.page, '[data-ad-id="2"]', 0);
  }
  assert.equal(ad2Hit.hitMatches, true, `Ad 2 not reachable by CDP touch: ${JSON.stringify(ad2Hit)}`);
  await cdpTouchTap(touchB.cdp, touchB.page, ad2Hit.hitPoint.x, ad2Hit.hitPoint.y);
  await touchB.page.locator('[data-testid="trade-detail-content"]').waitFor({ state: 'visible' });

  // 3B) §3.1 BEFORE DRAG: verify card 16 starts STRICTLY OUT OF VIEW!
  const card16BeforeDrag = await measureIntersectionAndHit(touchB.page, '[data-testid="trade-lot-card-15"]', 0);
  const modalScrollBefore = await touchB.page.evaluate(() => Math.round(document.querySelector('[data-testid="market-detail-modal"]').scrollTop));
  assert.equal(modalScrollBefore, 0, `Modal should start at scrollTop=0, got ${modalScrollBefore}`);
  assert.equal(card16BeforeDrag.visibleRatio, 0, `Card 16 MUST start completely out of view at 375x812: ${JSON.stringify(card16BeforeDrag)}`);
  assert.ok(card16BeforeDrag.rect.top >= 812, `Card 16 top must be >= 812 before drag, got ${card16BeforeDrag.rect.top}`);
  await capture(touchB.page, 'D03-touch-before-scroll-card16-375', { bloc: '10D-§3.1', step: 'Avant glissement CDP : carte 16 hors écran (scrollTop=0)', role: 'B', mode: 'tactile émulé CDP' });

  // Real CDP finger drags inside [data-testid="market-detail-modal"] to reach card 16!
  const dragToCard16 = await touchDragUntilVisible(
    touchB.cdp, touchB.page,
    '[data-testid="trade-lot-card-15"]', 0,
    '[data-testid="market-detail-modal"]',
    10,
  );
  const modalScrollAfter = await touchB.page.evaluate(() => Math.round(document.querySelector('[data-testid="market-detail-modal"]').scrollTop));
  assert.equal(dragToCard16.reached, true, `Card 16 not reached via real CDP touch drags: ${JSON.stringify(dragToCard16)}`);
  assert.ok(modalScrollAfter > 600, `Modal scrollTop must increase meaningfully via real CDP drags, got ${modalScrollAfter}`);
  // Extra small drag so there is room below card 16 for the inspection panel to appear in view too
  await cdpTouchDrag(touchB.cdp, touchB.page, 187, 620, 380, 10);
  const card16BeforeTap = await measureIntersectionAndHit(touchB.page, '[data-testid="trade-lot-card-15"]', 0);
  assert.equal(card16BeforeTap.visibleRatio, 1, `Card 16 must be 100% visible before coordinate tap: ${JSON.stringify(card16BeforeTap)}`);
  assert.equal(card16BeforeTap.hitMatches, true, `Card 16 hit point occluded before tap: ${JSON.stringify(card16BeforeTap)}`);

  // Tap card 16 at its exact visible coordinates via CDP Input.dispatchTouchEvent!
  await cdpTouchTap(touchB.cdp, touchB.page, card16BeforeTap.hitPoint.x, card16BeforeTap.hitPoint.y);
  await touchB.page.locator('[data-testid="inspected-trade-card"]').waitFor({ state: 'visible' });
  await touchB.page.waitForTimeout(380); // allow any CSS hover transition (320ms) to finish before measuring sticky zoom!

  // 3C) §3.3 MEASURE STICKY ZOOM ON CARD 16 AFTER TAP AT 375px!
  const stickyZoomMeasure = await touchB.page.evaluate(() => {
    const btn = document.querySelector('[data-testid="trade-lot-card-15"]');
    const frame = btn?.querySelector('.card-frame');
    const insp = document.querySelector('[data-testid="inspected-trade-card"]');
    const closeBtn = insp?.querySelector('button');
    const br = btn.getBoundingClientRect();
    const fr = frame.getBoundingClientRect();
    const ir = insp.getBoundingClientRect();
    const cr = closeBtn?.getBoundingClientRect();
    const st = getComputedStyle(frame);
    const overlapLeft = Math.max(fr.left, ir.left);
    const overlapTop = Math.max(fr.top, ir.top);
    const overlapRight = Math.min(fr.right, ir.right);
    const overlapBottom = Math.min(fr.bottom, ir.bottom);
    const overlapW = Math.max(0, overlapRight - overlapLeft);
    const overlapH = Math.max(0, overlapBottom - overlapTop);
    const closeHit = cr ? document.elementFromPoint(cr.left + cr.width / 2, cr.top + cr.height / 2) : null;
    return {
      viewportWidth: window.innerWidth,
      hasHoverZoomClass: frame.classList.contains('hover-zoom'),
      matchesHover: frame.matches(':hover'),
      computedScale: st.scale,
      computedTranslate: st.translate,
      computedZIndex: st.zIndex,
      buttonRect: { left: Math.round(br.left), top: Math.round(br.top), right: Math.round(br.right), bottom: Math.round(br.bottom), width: Math.round(br.width), height: Math.round(br.height) },
      frameRect: { left: Math.round(fr.left), top: Math.round(fr.top), right: Math.round(fr.right), bottom: Math.round(fr.bottom), width: Math.round(fr.width), height: Math.round(fr.height) },
      inspectedRect: { left: Math.round(ir.left), top: Math.round(ir.top), right: Math.round(ir.right), bottom: Math.round(ir.bottom) },
      overflowsRightPx: Math.round(fr.right - window.innerWidth),
      overflowsLeftPx: Math.round(-fr.left),
      overlapsInspection: overlapW > 1 && overlapH > 1,
      overlapPx: { width: Math.round(overlapW), height: Math.round(overlapH) },
      inspectedTitle: insp.querySelector('h3')?.textContent?.trim() || '',
      closeBtnUnoccluded: Boolean(closeBtn && closeHit && (closeBtn === closeHit || closeBtn.contains(closeHit))),
    };
  });
  assert.ok(stickyZoomMeasure.inspectedTitle.includes('Modele Cache 16e'), `Card 16 inspection title mismatch: ${stickyZoomMeasure.inspectedTitle}`);
  await capture(touchB.page, 'D04-touch-card16-inspected-375', { bloc: '10D-§3.3', step: 'Tap CDP sur carte 16 à 375px : mesure zoom persistant et inspection', role: 'B', mode: 'tactile émulé CDP' });

  report.s31_touchScrollCdp = {
    card16BeforeDrag: { modalScrollTop: modalScrollBefore, rect: card16BeforeDrag.rect, visibleRatio: card16BeforeDrag.visibleRatio },
    dragStepsCount: dragToCard16.steps.length - 1,
    card16AfterDrag: { modalScrollTop: modalScrollAfter, rect: card16BeforeTap.rect, visibleRatio: card16BeforeTap.visibleRatio, hitPoint: card16BeforeTap.hitPoint, hitMatches: card16BeforeTap.hitMatches },
    inspectedTitle: stickyZoomMeasure.inspectedTitle,
  };
  report.s33_stickyZoom.touch375Card16 = stickyZoomMeasure;

  check(
    'S33_NO_STICKY_ZOOM_OVERFLOW_OR_OVERLAP',
    stickyZoomMeasure.overflowsRightPx <= 0 && !stickyZoomMeasure.overlapsInspection && stickyZoomMeasure.computedScale !== '1.6',
    `C4-07 sticky touch zoom defect reproduced: scale=${stickyZoomMeasure.computedScale}, overflowsRightPx=${stickyZoomMeasure.overflowsRightPx}, overlapsInspection=${stickyZoomMeasure.overlapsInspection}, overlapPx=${JSON.stringify(stickyZoomMeasure.overlapPx)}`,
  );

  // Close inspection via real CDP touch tap on "Fermer l'inspection"!
  const closeInspDrag = await touchDragUntilVisible(touchB.cdp, touchB.page, '[data-testid="inspected-trade-card"] button', 0, '[data-testid="market-detail-modal"]', 4);
  assert.equal(closeInspDrag.reached, true, `Close inspection button not reachable: ${JSON.stringify(closeInspDrag)}`);
  await cdpTouchTap(touchB.cdp, touchB.page, closeInspDrag.final.hitPoint.x, closeInspDrag.final.hitPoint.y);
  await touchB.page.locator('[data-testid="inspected-trade-card"]').waitFor({ state: 'detached' });
  report.s33_stickyZoom.inspectionClosedCleanly = true;

  // 3D) §3.3 HYBRID MODE SWITCH CHECK (touch tap -> no sticky zoom -> real mouse move -> pointer zoom restored!)
  await hybridB.page.goto(`${origin}/inazuma/market`, { waitUntil: 'domcontentloaded' });
  await hybridB.page.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });
  await hybridB.page.locator('[data-ad-id="2"]').click();
  await hybridB.page.locator('[data-testid="trade-detail-content"]').waitFor({ state: 'visible' });
  const hybCard0 = await measureIntersectionAndHit(hybridB.page, '[data-testid="trade-lot-card-0"]', 0);
  await cdpTouchTap(hybridB.cdp, hybridB.page, hybCard0.hitPoint.x, hybCard0.hitPoint.y);
  await hybridB.page.waitForTimeout(380);
  const hybAfterTouch = await hybridB.page.evaluate(() => {
    const f = document.querySelector('[data-testid="trade-lot-card-0"] .card-frame');
    return { scale: getComputedStyle(f).scale, hasHoverZoom: f.classList.contains('hover-zoom') };
  });
  // Now switch mode: move real mouse pointer over card 0 (from outside -> inside)!
  await hybridB.page.mouse.move(10, 10);
  await hybridB.page.waitForTimeout(60);
  await hybridB.page.mouse.move(hybCard0.hitPoint.x, hybCard0.hitPoint.y);
  await hybridB.page.waitForTimeout(380);
  const hybAfterMouse = await hybridB.page.evaluate(() => {
    const f = document.querySelector('[data-testid="trade-lot-card-0"] .card-frame');
    return { scale: getComputedStyle(f).scale, hasHoverZoom: f.classList.contains('hover-zoom') };
  });
  report.s33_stickyZoom.hybridModeSwitch = { afterTouchTap: hybAfterTouch, afterMouseMove: hybAfterMouse };
  check(
    'S33_HYBRID_TOUCH_THEN_MOUSE',
    hybAfterTouch.scale !== '1.6' && hybAfterMouse.scale === '1.6' && hybAfterMouse.hasHoverZoom,
    `Hybrid mode switch failed: afterTouch=${JSON.stringify(hybAfterTouch)}, afterMouse=${JSON.stringify(hybAfterMouse)}`,
  );

  // =========================================================================
  // PART 4 · §3.2 ACCEPTANCE 16v16 AT 375px CDP TOUCH + §3.4 CONSULTATION / ABANDON / CONFIRMATION PROOF
  // =========================================================================
  const isBusinessMutationPost = (h) =>
    h.method === 'POST' &&
    !h.path.endsWith('/operations') &&
    !h.path.endsWith('/ads/recheck') &&
    !h.path.endsWith('/notices/ack') &&
    !h.path.endsWith('/selection') &&
    h.path !== '/api/inazuma/users/me/initialize';

  // Verify ZERO business mutations during all touch browsing + card 16 inspection so far!
  const touchHttpSoFar = httpLog.slice(httpIdxBeforeTouch).filter((h) => h.session === 'B');
  const consultMutations = touchHttpSoFar.filter(isBusinessMutationPost);
  assert.equal(consultMutations.length, 0, `Consultation must trigger ZERO business POSTs, got ${JSON.stringify(consultMutations)}`);
  const dbAfterConsult = await getDbSnapshot();
  assert.deepEqual(dbAfterConsult, dbBeforeTouch, 'DB must be strictly identical after consultation');

  // Scroll via CDP touch drag down to D's 16-card VALIDATED offer toggle on Trade Ad 2 -> tap toggle -> tap Accept!
  const offerToggleDrag = await touchDragUntilVisible(
    touchB.cdp, touchB.page,
    `[data-testid="offer-touch-toggle-${offer16Id}"]`, 0,
    '[data-testid="market-detail-modal"]',
    10,
  );
  assert.equal(offerToggleDrag.reached, true, `Offer toggle not reached by CDP drag: ${JSON.stringify(offerToggleDrag)}`);
  await cdpTouchTap(touchB.cdp, touchB.page, offerToggleDrag.final.hitPoint.x, offerToggleDrag.final.hitPoint.y);
  await touchB.page.locator(`[data-testid="trade-offer-tooltip-${offer16Id}"]`).waitFor({ state: 'visible' });

  const acceptActionHit = await measureIntersectionAndHit(touchB.page, `[data-testid="offer-action-accept-${offer16Id}"]`, 0);
  assert.equal(acceptActionHit.hitMatches, true, `Accept action button occluded: ${JSON.stringify(acceptActionHit)}`);
  await cdpTouchTap(touchB.cdp, touchB.page, acceptActionHit.hitPoint.x, acceptActionHit.hitPoint.y);
  await touchB.page.locator('[data-testid="trade-lot-comparison"]').waitFor({ state: 'visible' });

  // Measure stacked layout at 375px + CDP drag inside both 16-card lots + buttons
  const accLayout375 = await touchB.page.evaluate(() => {
    const g = document.querySelector('[data-testid="trade-comparison-given"]').getBoundingClientRect();
    const r = document.querySelector('[data-testid="trade-comparison-received"]').getBoundingClientRect();
    return { layout: r.top >= g.bottom - 2 ? 'stacked-vertical' : 'side-by-side' };
  });
  assert.equal(accLayout375.layout, 'stacked-vertical');

  const accGiven375 = await touchDragUntilVisible(
    touchB.cdp, touchB.page,
    '[data-testid="trade-comparison-given"] .market-card-thumb--mini', 15,
    '[data-testid="trade-comparison-given"] .overflow-y-auto',
  );
  assert.equal(accGiven375.reached, true, `Accept 375px given 16th card not reached: ${JSON.stringify(accGiven375)}`);
  assert.ok(accGiven375.final.text.includes('Modele Cache 16e'));
  await capture(touchB.page, 'D06-accept-16v16-375-given', { bloc: '10D-§3.2', step: 'Acceptation 16v16 tactile 375px : 16e carte cédée atteinte par glissement CDP', role: 'B', mode: 'tactile émulé CDP' });

  await touchDragUntilVisible(touchB.cdp, touchB.page, '[data-testid="trade-comparison-received"] h3', 0, 'dialog[open]');
  const accReceived375 = await touchDragUntilVisible(
    touchB.cdp, touchB.page,
    '[data-testid="trade-comparison-received"] .market-card-thumb--mini', 15,
    '[data-testid="trade-comparison-received"] .overflow-y-auto',
  );
  assert.equal(accReceived375.reached, true, `Accept 375px received 16th card not reached: ${JSON.stringify(accReceived375)}`);
  assert.ok(accReceived375.final.text.includes('Offre Carte 16e'));

  const accConfirmBtn375 = await touchDragUntilVisible(touchB.cdp, touchB.page, '[data-testid="confirm-dialog-confirm"]', 0, 'dialog[open]');
  const accCancelBtn375 = await measureIntersectionAndHit(touchB.page, '[data-testid="confirm-dialog-cancel"]', 0);
  assert.equal(accConfirmBtn375.reached, true);
  assert.equal(accCancelBtn375.hitMatches, true);
  await capture(touchB.page, 'D07-accept-16v16-375-received-actions', { bloc: '10D-§3.2', step: 'Acceptation 16v16 tactile 375px : 16e carte reçue et commandes visibles', role: 'B', mode: 'tactile émulé CDP' });

  // ABANDON in touch -> ZERO business POST, DB strictly identical!
  await cdpTouchTap(touchB.cdp, touchB.page, accCancelBtn375.hitPoint.x, accCancelBtn375.hitPoint.y);
  await touchB.page.locator('[data-testid="trade-lot-comparison"]').waitFor({ state: 'detached' });
  const mutationsAfterAbandon = httpLog.slice(httpIdxBeforeTouch).filter((h) => h.session === 'B' && isBusinessMutationPost(h));
  assert.equal(mutationsAfterAbandon.length, 0, `Abandoning accept dialog must send ZERO business POSTs, got ${JSON.stringify(mutationsAfterAbandon)}`);
  const dbAfterAbandon = await getDbSnapshot();
  assert.deepEqual(dbAfterAbandon, dbBeforeTouch, 'DB must remain strictly identical after abandoning accept confirmation');

  // CONFIRM in touch -> trace exact route, HTTP status, business response, separate auxiliary POSTs, verify DB & UI!
  const httpIdxBeforeConfirm = httpLog.length;
  const offerToggleHit2 = await measureIntersectionAndHit(touchB.page, `[data-testid="offer-touch-toggle-${offer16Id}"]`, 0);
  await cdpTouchTap(touchB.cdp, touchB.page, offerToggleHit2.hitPoint.x, offerToggleHit2.hitPoint.y);
  await touchB.page.locator(`[data-testid="trade-offer-tooltip-${offer16Id}"]`).waitFor({ state: 'visible' });
  const acceptActionHit2 = await measureIntersectionAndHit(touchB.page, `[data-testid="offer-action-accept-${offer16Id}"]`, 0);
  await cdpTouchTap(touchB.cdp, touchB.page, acceptActionHit2.hitPoint.x, acceptActionHit2.hitPoint.y);
  await touchB.page.locator('[data-testid="trade-lot-comparison"]').waitFor({ state: 'visible' });

  const confirmBtnFinal = await touchDragUntilVisible(touchB.cdp, touchB.page, '[data-testid="confirm-dialog-confirm"]', 0, 'dialog[open]');
  assert.equal(confirmBtnFinal.reached, true);
  await cdpTouchTap(touchB.cdp, touchB.page, confirmBtnFinal.final.hitPoint.x, confirmBtnFinal.final.hitPoint.y);
  await touchB.page.locator('[data-testid="market-detail-modal"]').waitFor({ state: 'detached', timeout: 8000 });
  await touchB.page.waitForTimeout(500);

  // Analyze exact HTTP POSTs triggered by confirmation!
  const postsDuringConfirm = httpLog.slice(httpIdxBeforeConfirm).filter((h) => h.session === 'B' && h.method === 'POST');
  const expectedAcceptPath = `/api/inazuma/market/trades/2/offers/${offer16Id}/accept`;
  const acceptCalls = postsDuringConfirm.filter((h) => h.path === expectedAcceptPath);
  const auxiliaryPosts = postsDuringConfirm.filter((h) => h.path !== expectedAcceptPath);

  assert.equal(acceptCalls.length, 1, `Expected exactly 1 POST ${expectedAcceptPath}, got ${JSON.stringify(postsDuringConfirm)}`);
  assert.equal(acceptCalls[0].status, 200, `Accept status must be 200: ${JSON.stringify(acceptCalls[0])}`);
  assert.deepEqual(acceptCalls[0].resBody, { ok: true }, `Accept response body must be {ok:true}: ${JSON.stringify(acceptCalls[0])}`);

  // Verify DB snapshot after confirmation!
  const dbAfterConfirm = await getDbSnapshot();
  assert.equal(dbAfterConfirm.ad2Exists, false, 'Trade Ad 2 must be physically deleted after acceptance');
  assert.equal(dbAfterConfirm.ad2OffersCount, 0, 'All offers on Ad 2 must be deleted');
  assert.equal(dbAfterConfirm.auctionSalesCount, 0, 'Trade must create ZERO auction_sale rows');
  assert.equal(dbAfterConfirm.bOwns230to245, 0, 'Seller B must no longer own 230..245');
  assert.equal(dbAfterConfirm.dOwns230to245, 16, 'Offerer D must now own all 16 cards 230..245');
  assert.equal(dbAfterConfirm.dOwns300to315, 0, 'Offerer D must no longer own 300..315');
  assert.equal(dbAfterConfirm.bOwns300to315, 16, 'Seller B must now own all 16 cards 300..315');
  assert.equal(dbAfterConfirm.lockedInTraded32, 0, 'All 32 traded cards must have is_locked=false');
  assert.equal(dbAfterConfirm.cooldownOnTraded32, 32, 'All 32 acquired cards must have 72h sale_available_at');
  assert.equal(dbAfterConfirm.bGold, dbBeforeTouch.bGold, 'Seller B gold unchanged by trade');
  assert.equal(dbAfterConfirm.dGold, dbBeforeTouch.dGold, 'Offerer D gold unchanged by trade');
  assert.deepEqual(dbAfterConfirm.witnessC, dbBeforeTouch.witnessC, 'Witness C must be 100% untouched');

  // Verify updated views in browser (Ad 2 gone from Market grid; B sees newly acquired model 110 in Collection!)
  const ad2InGridAfter = await touchB.page.locator('[data-ad-id="2"]').count();
  assert.equal(ad2InGridAfter, 0, 'Ad 2 must no longer be openable in Market grid');
  await deskB.page.goto(`${origin}/inazuma/collection/me`, { waitUntil: 'domcontentloaded' });
  await deskB.page.locator('.player-grid').first().waitFor({ state: 'visible' });
  const bCollectionHasModel110 = await deskB.page.locator('.player-grid', { hasText: /Offre Carte 16e/i }).count();
  assert.ok(bCollectionHasModel110 > 0, 'Seller B Collection must display newly acquired model 110 ("Offre Carte 16e")');

  report.s32_lotComparison16v16.offerAccept = {
    desktop1440: {
      layout: deskAcceptLayout.layout,
      given16: { reached: deskAcceptGiven.reached, visibleRatio: deskAcceptGiven.final.visibleRatio, hitMatches: deskAcceptGiven.final.hitMatches, text: deskAcceptGiven.final.text },
      received16: { reached: deskAcceptReceived.reached, visibleRatio: deskAcceptReceived.final.visibleRatio, hitMatches: deskAcceptReceived.final.hitMatches, text: deskAcceptReceived.final.text },
      confirmBtn: { visibleRatio: deskAcceptConfirm.visibleRatio, hitMatches: deskAcceptConfirm.hitMatches },
    },
    mobile375: {
      layout: accLayout375.layout,
      given16: { reached: accGiven375.reached, visibleRatio: accGiven375.final.visibleRatio, hitMatches: accGiven375.final.hitMatches, text: accGiven375.final.text, drags: accGiven375.steps.length - 1 },
      received16: { reached: accReceived375.reached, visibleRatio: accReceived375.final.visibleRatio, hitMatches: accReceived375.final.hitMatches, text: accReceived375.final.text, drags: accReceived375.steps.length - 1 },
      confirmBtn: { visibleRatio: accConfirmBtn375.final.visibleRatio, hitMatches: accConfirmBtn375.final.hitMatches },
      cancelBtn: { visibleRatio: accCancelBtn375.visibleRatio, hitMatches: accCancelBtn375.hitMatches },
    },
  };

  report.s34_actionSettlement = {
    offerId: offer16Id,
    adId: '2',
    consultBusinessMutations: consultMutations.length,
    abandonBusinessMutations: mutationsAfterAbandon.length,
    acceptCall: acceptCalls[0],
    auxiliaryPosts: auxiliaryPosts.map((h) => ({ method: h.method, path: h.path, status: h.status })),
    dbBefore: dbBeforeTouch,
    dbAfterConsultMatchesBefore: true,
    dbAfterAbandonMatchesBefore: true,
    dbAfterConfirm,
    uiViewsUpdated: { ad2InGridAfter, bCollectionHasModel110 },
  };

  assert.equal(pageErrors.length, 0, `Page errors: ${JSON.stringify(pageErrors)}`);
  assert.equal(consoleErrors.length, 0, `Console errors: ${JSON.stringify(consoleErrors)}`);

  writeFileSync(resolve(auditDir, 'd01-complement-proof.json'), JSON.stringify({
    report,
    httpCount: httpLog.length,
    sseCount: sseLog.length,
    visualsIndex,
  }, null, 2));

  if (report.failures.length > 0) {
    console.log('10D_COMPLEMENT_FAILURES=' + JSON.stringify(report.failures));
    process.exit(1);
  }
  console.log('10D_COMPLEMENT_OK');
} finally {
  await deskA.ctx.close().catch(() => {});
  await deskB.ctx.close().catch(() => {});
  await touchB.ctx.close().catch(() => {});
  await touchA.ctx.close().catch(() => {});
  await hybridB.ctx.close().catch(() => {});
  await browser.close().catch(() => {});
  await server.close().catch(() => {});
}
