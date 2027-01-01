// Lot 10C · C1 (Recherche, tris et chargement) & C2 (Grille stable et navigation de retour)
// Runs the REAL unmodified Vue app against real Ktor Netty + PostgreSQL 17.12 + LISTEN/NOTIFY.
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
const [tokenA, tokenB, tokenC, idA, idB, idC] = stdinLines;
assert.ok(tokenA && tokenB && tokenC && idA && idB && idC, '3 JWTs + 3 UUIDs required');

const outDir = process.env.MARKET_LOT10C_OUT_DIR
  ? resolve(process.env.MARKET_LOT10C_OUT_DIR)
  : resolve('../docs/marche/marche-lot-10c/tmp-10c');
const visDir = resolve(outDir, 'visuels', 'C1C2');
const auditDir = resolve(outDir, 'audit');
mkdirSync(visDir, { recursive: true });
mkdirSync(auditDir, { recursive: true });

const assetsRoot = resolve('../backend-root/inazuma-tcg/src/main/resources/images/inz-tcg');

const httpLog = [];
const imageRequests = [];
const sseLog = [];
const visualsIndex = [];
const pageErrors = [];
const consoleErrors = [];
const timeline = [];
let delayRule = null; // { match: string, ms: number, hits: number }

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

const uuidToAccount = new Map([[idA, 'A'], [idB, 'B'], [idC, 'C']]);

const server = await createServer({
  server: { host: '127.0.0.1', port: 5491, strictPort: false, ws: false, hmr: false },
  define: {
    'import.meta.env.VITE_API_BASE_URL': JSON.stringify('/ktor/api'),
    'import.meta.env.VITE_BACKEND_URL': JSON.stringify(''),
  },
  plugins: [
    {
      name: 'lot10c-ktor-proxy',
      configureServer(viteServer) {
        viteServer.middlewares.use((req, res, next) => {
          const urlStr = req.url || '';
          if (urlStr.startsWith('/images/inz-tcg/')) {
            imageRequests.push({ ts: new Date().toISOString(), url: urlStr });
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
            const activeDelay = delayRule && targetPath.includes(delayRule.match) ? delayRule : null;
            if (activeDelay) activeDelay.hits++;

            const forward = () => {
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
                      let json = null;
                      try { json = txt ? JSON.parse(txt) : null; } catch {}
                      httpLog.push({
                        ts: startedAt,
                        durationMs: Date.now() - t0,
                        session,
                        method: req.method,
                        path: targetPath.replace(idA, '{A}').replace(idB, '{B}').replace(idC, '{C}'),
                        status: upRes.statusCode,
                        delayedMs: activeDelay ? activeDelay.ms : 0,
                        itemIds: Array.isArray(json?.items) ? json.items.map((x) => x.id) : undefined,
                        nextCursor: json?.nextCursor ?? undefined,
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
            };

            if (activeDelay) {
              let clientClosed = false;
              res.on('close', () => { clientClosed = true; });
              setTimeout(() => {
                if (clientClosed) {
                  httpLog.push({
                    ts: startedAt,
                    durationMs: Date.now() - t0,
                    session,
                    method: req.method,
                    path: targetPath,
                    status: null,
                    abortedBeforeUpstream: true,
                    delayedMs: activeDelay.ms,
                  });
                  return;
                }
                forward();
              }, activeDelay.ms);
            } else {
              forward();
            }
          });
        });
      },
    },
    {
      name: 'lot10c-supabase-stub',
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

async function controlMutation(payload) {
  const res = await fetch(`http://127.0.0.1:${ktorPort}/test-control/mutation`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(payload),
  });
  assert.equal(res.status, 200, `mutation ${JSON.stringify(payload)} failed`);
  return res.json();
}

async function advanceClock(offsetSeconds, sweep = false) {
  const res = await fetch(`http://127.0.0.1:${ktorPort}/test-control/clock`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ offsetSeconds, sweep }),
  });
  assert.equal(res.status, 200, `clock ${offsetSeconds} failed`);
  return res.json();
}

async function createSession(label, userId, token) {
  const ctx = await browser.newContext({
    viewport: { width: 1440, height: 900 },
    hasTouch: true,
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
  if (label === 'A') {
    await page.goto(`${origin}/inazuma/home`, { waitUntil: 'domcontentloaded' });
    await page.locator('[data-testid="home-market-button"]').waitFor({ state: 'visible' });
    imageRequests.length = 0; // Measure Market image requests cleanly, excluding Home locker preview
    await page.locator('[data-testid="home-market-button"]').click();
  } else {
    await page.goto(`${origin}/inazuma/market`, { waitUntil: 'domcontentloaded' });
  }
  try {
    await page.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });
  } catch (err) {
    const bodyTxt = await page.evaluate(() => document.body.innerText.slice(0, 600)).catch(() => '');
    console.error(`[createSession:${label}] url=${page.url()} pageErrors=${JSON.stringify(pageErrors)} consoleErrors=${JSON.stringify(consoleErrors)} httpErrors=${JSON.stringify(httpLog.filter((h) => h.status >= 400))} body=${bodyTxt}`);
    throw err;
  }
  const deadline = Date.now() + 8000;
  while (Date.now() < deadline) {
    if (sseLog.some((e) => e.session === label && e.event === 'connected')) break;
    await page.waitForTimeout(50);
  }
  assert.ok(sseLog.some((e) => e.session === label && e.event === 'connected'), `SSE not connected for ${label}`);
  return { ctx, page, label };
}

async function capture(page, name, meta, viewport = { width: 1440, height: 900 }) {
  const prev = page.viewportSize() || { width: 1440, height: 900 };
  if (prev.width !== viewport.width || prev.height !== viewport.height) {
    await page.setViewportSize(viewport);
    await page.waitForTimeout(150);
  }
  const file = `${name}-${viewport.width}x${viewport.height}.png`;
  await page.screenshot({ path: resolve(visDir, file) });
  visualsIndex.push({ file: `C1C2/${file}`, viewport: `${viewport.width}x${viewport.height}`, ...meta });
  if (prev.width !== viewport.width || prev.height !== viewport.height) {
    await page.setViewportSize(prev);
    await page.waitForTimeout(80);
  }
}

async function getGridIds(page) {
  return page.evaluate(() =>
    Array.from(document.querySelectorAll('[data-testid="market-grid"] > *')).map((el) => ({
      kind: el.hasAttribute('data-ad-id') ? 'ad' : el.hasAttribute('data-neutral-ad-id') ? 'neutral' : 'other',
      id: el.getAttribute('data-ad-id') || el.getAttribute('data-neutral-ad-id') || '',
    })),
  );
}

async function measureViewportState(page, targetAdId) {
  return page.evaluate((tid) => {
    const cards = Array.from(document.querySelectorAll('[data-testid="market-grid"] [data-ad-id]'));
    const firstVisible = cards.find((c) => c.getBoundingClientRect().bottom > 0) || null;
    const targetIdx = cards.findIndex((c) => c.getAttribute('data-ad-id') === tid);
    const target = targetIdx >= 0 ? cards[targetIdx] : null;
    const activeTabBtn = document.querySelector('[role="tab"][aria-selected="true"]');
    const sortEl = document.querySelector('[data-testid="market-sort"]');
    const chip = document.querySelector('[data-testid="selected-model-chip"]');
    return {
      tab: activeTabBtn?.getAttribute('data-testid') || null,
      sort: sortEl ? sortEl.value : null,
      selectedModelChip: chip?.textContent?.trim() || null,
      loadedCount: cards.length,
      scrollY: Math.round(window.scrollY),
      firstVisibleId: firstVisible?.getAttribute('data-ad-id') || null,
      firstVisibleTop: firstVisible ? Math.round(firstVisible.getBoundingClientRect().top) : null,
      targetId: tid,
      targetTop: target ? Math.round(target.getBoundingClientRect().top) : null,
      neighbors: targetIdx >= 0 ? [
        targetIdx > 0 ? cards[targetIdx - 1].getAttribute('data-ad-id') : null,
        targetIdx + 1 < cards.length ? cards[targetIdx + 1].getAttribute('data-ad-id') : null,
      ] : [],
      activeElementAdId: document.activeElement?.getAttribute?.('data-ad-id') || null,
    };
  }, targetAdId);
}

const report = {
  c1: {},
  c2: {},
};

const sessA = await createSession('A', idA, tokenA);
const sessB = await createSession('B', idB, tokenB);
const pageA = sessA.page;
const pageB = sessB.page;

try {
  // =========================================================================
  // C1.1 · 3 REAL SUCCESSIVE LOADS (24 -> 48 -> 62 -> Fin de la liste) + LAZY VISUALS
  // =========================================================================
  await pageA.waitForTimeout(250);
  const p1Slots = await getGridIds(pageA);
  const p1Ids = p1Slots.map((s) => s.id);
  assert.equal(p1Ids.length, 24, `Page 1 expected 24 ads, got ${p1Ids.length}`);

  // Check off-screen diodes BEFORE loading page 3! (Ad 55 is seller diode on page 3, Ad 54 is participant diode on page 3)
  const offScreenDiodesBeforePage3 = {
    sellerTabDiodeVisible: await pageA.locator('[data-testid="tab-diode-MY_ADS"]').isVisible(),
    offersTabDiodeVisible: await pageA.locator('[data-testid="tab-diode-MY_OFFERS"]').isVisible(),
    ad54InDom: p1Ids.includes('54'),
    ad55InDom: p1Ids.includes('55'),
  };
  assert.equal(offScreenDiodesBeforePage3.sellerTabDiodeVisible, true, 'MY_ADS diode must be ON for off-screen ad 55');
  assert.equal(offScreenDiodesBeforePage3.offersTabDiodeVisible, true, 'MY_OFFERS diode must be ON for off-screen ad 54');
  assert.equal(offScreenDiodesBeforePage3.ad54InDom, false);
  assert.equal(offScreenDiodesBeforePage3.ad55InDom, false);
  report.c2.offScreenDiodesBeforePage3 = offScreenDiodesBeforePage3;

  // Check image requests on page 1 BEFORE scrolling (lazy visuals check!)
  const page1ImgsBeforeScroll = imageRequests.map((r) => r.url);
  const lazyCheck = {
    m101LoadedOnPage1Top: page1ImgsBeforeScroll.some((u) => u.includes('m=101')),
    m109LoadedBeforeScrollToBottomOfPage1: page1ImgsBeforeScroll.some((u) => u.includes('m=109')),
    m107LoadedBeforePage2: page1ImgsBeforeScroll.some((u) => u.includes('m=107')),
    m108LoadedBeforePage3: page1ImgsBeforeScroll.some((u) => u.includes('m=108')),
    imgElementsLazyAttrCount: await pageA.evaluate(() => ({
      totalImgs: document.querySelectorAll('[data-testid="market-grid"] img').length,
      lazyImgs: document.querySelectorAll('[data-testid="market-grid"] img[loading="lazy"]').length,
    })),
  };
  assert.equal(lazyCheck.m107LoadedBeforePage2, false, 'Page 2 visuals (m=107) must NOT load before page 2');
  assert.equal(lazyCheck.m108LoadedBeforePage3, false, 'Page 3 visuals (m=108) must NOT load before page 3');
  report.c1.lazyCheckBeforeScroll = lazyCheck;
  console.log('C1_LAZY_BEFORE_SCROLL=' + JSON.stringify(lazyCheck));

  // Trigger page 2 via real scroll / button
  await pageA.locator('[data-testid="market-load-more"]').scrollIntoViewIfNeeded();
  await pageA.waitForFunction(() => document.querySelectorAll('[data-testid="market-grid"] [data-ad-id]').length >= 48);
  const p2Slots = await getGridIds(pageA);
  const p2Ids = p2Slots.map((s) => s.id);
  assert.equal(p2Ids.length, 48, `After page 2 expected 48 ads, got ${p2Ids.length}`);
  assert.deepEqual(p2Ids.slice(0, 24), p1Ids, 'Page 1 IDs must remain strictly stable after page 2');
  assert.equal(new Set(p2Ids).size, 48, 'Zero duplicates after page 2');

  // Trigger page 3
  await pageA.locator('[data-testid="market-load-more"]').scrollIntoViewIfNeeded();
  await pageA.waitForFunction(() => document.querySelectorAll('[data-testid="market-grid"] [data-ad-id]').length >= 62);
  await pageA.locator('[data-testid="market-end-of-list"]').waitFor({ state: 'visible' });
  const p3Slots = await getGridIds(pageA);
  const p3Ids = p3Slots.map((s) => s.id);
  assert.equal(p3Ids.length, 62, `After page 3 expected 62 ads, got ${p3Ids.length}`);
  assert.deepEqual(p3Ids.slice(0, 48), p2Ids, 'Pages 1-2 IDs must remain strictly stable after page 3');
  assert.equal(new Set(p3Ids).size, 62, 'Zero duplicates after page 3');
  // Verify scheduled ads 60,61,62 sit at the end of TIME_ASC
  assert.deepEqual(p3Ids.slice(-3), ['60', '61', '62'], 'Scheduled ads must follow active ads in TIME_ASC');

  // Compare server HTTP responses per page with displayed DOM IDs
  const listCallsA = httpLog.filter((h) => h.session === 'A' && h.method === 'GET' && h.path.startsWith('/api/inazuma/market/ads?tab=MARKET'));
  const serverPageIds = listCallsA.slice(0, 3).map((h) => h.itemIds);
  assert.deepEqual(serverPageIds.flat(), p3Ids, 'Displayed DOM IDs across 3 pages must match server page responses exactly');

  // Verify m=107 and m=108 loaded once scrolled onto pages 2 and 3
  const imgsAfterPage3 = imageRequests.map((r) => r.url);
  assert.ok(imgsAfterPage3.some((u) => u.includes('m=107')), 'Page 2 visual m=107 should load when page 2 is visible');
  assert.ok(imgsAfterPage3.some((u) => u.includes('m=108')), 'Page 3 visual m=108 should load when page 3 is visible');
  assert.ok(imgsAfterPage3.some((u) => u.includes('m=109')), 'Bottom of page 1 visual m=109 should load once scrolled into view');

  // Strict check for within-page lazy loading of off-screen card #23 (m=109):
  const lazyFailed = lazyCheck.m109LoadedBeforeScrollToBottomOfPage1 === true;
  if (lazyFailed) {
    report.c1.lazyDefect = `Off-screen card #23 on page 1 (m=109) loaded eagerly before scrolling! lazyCheck=${JSON.stringify(lazyCheck)}`;
    if (process.env.MARKET_10C_COLLECT_ALL !== '1') {
      assert.equal(lazyCheck.m109LoadedBeforeScrollToBottomOfPage1, false, `C1_LAZY_DEFECT: ${report.c1.lazyDefect}`);
    }
  }

  report.c1.threePages = {
    page1Count: p1Ids.length,
    page2Count: p2Ids.length,
    page3Count: p3Ids.length,
    page1Ids: p1Ids,
    page2NewIds: p2Ids.slice(24),
    page3NewIds: p3Ids.slice(48),
    endOfListText: (await pageA.locator('[data-testid="market-end-of-list"]').textContent())?.trim(),
  };

  await capture(pageA, 'C1-01-page3-end-of-list', { bloc: 'C1', step: '3 pages chargées + Fin de la liste', role: 'A', mode: 'souris' });

  // =========================================================================
  // C2.1 · NAVIGATION RETURN ON PAGE 3 (DETAIL, OFFER EDITOR ABANDON, LEAVE/RETURN)
  // =========================================================================
  // Scroll card 52 into middle of viewport on page 3
  const card52 = pageA.locator('[data-ad-id="52"]');
  await card52.scrollIntoViewIfNeeded();
  await pageA.evaluate(() => {
    const el = document.querySelector('[data-ad-id="52"]');
    if (el) window.scrollBy(0, el.getBoundingClientRect().top - 260);
  });
  await pageA.waitForTimeout(120);
  const beforeDetail = await measureViewportState(pageA, '52');
  assert.equal(beforeDetail.loadedCount, 62);
  assert.deepEqual(beforeDetail.neighbors, ['51', '53']);

  // Open detail of card 52 -> close -> compare
  await card52.click();
  await pageA.locator('[data-testid="trade-detail-content"]').waitFor({ state: 'visible' });
  await pageA.locator('[data-testid="close-detail"]').click();
  await pageA.locator('[data-testid="market-detail-modal"]').waitFor({ state: 'detached' });
  await pageA.waitForTimeout(150);
  const afterDetailClose = await measureViewportState(pageA, '52');
  assert.equal(afterDetailClose.tab, beforeDetail.tab);
  assert.equal(afterDetailClose.sort, beforeDetail.sort);
  assert.equal(afterDetailClose.loadedCount, 62);
  assert.deepEqual(afterDetailClose.neighbors, beforeDetail.neighbors);
  assert.ok(Math.abs(afterDetailClose.targetTop - beforeDetail.targetTop) <= 8, `Anchor drifted after detail close: before=${beforeDetail.targetTop}, after=${afterDetailClose.targetTop}`);
  assert.equal(afterDetailClose.activeElementAdId, '52', 'Focus must return to opened card 52');

  // Repeat after entering offer editor then abandoning ("Annuler l'offre")
  await card52.click();
  await pageA.locator('[data-testid="trade-offer-toggle-btn"]').click();
  await pageA.locator('[data-testid="trade-offer-editor"]').waitFor({ state: 'visible' });
  const reqCountBeforeAbandon = httpLog.filter((h) => h.session === 'A' && h.method === 'POST').length;
  await pageA.locator('[data-testid="trade-offer-toggle-btn"]').click(); // "Annuler l'offre"
  await pageA.locator('[data-testid="trade-offer-editor"]').waitFor({ state: 'detached' });
  const reqCountAfterAbandon = httpLog.filter((h) => h.session === 'A' && h.method === 'POST').length;
  assert.equal(reqCountAfterAbandon, reqCountBeforeAbandon, 'Abandoning offer editor must send ZERO POST requests');
  await pageA.locator('[data-testid="close-detail"]').click();
  await pageA.locator('[data-testid="market-detail-modal"]').waitFor({ state: 'detached' });
  await pageA.waitForTimeout(150);
  const afterEditorAbandon = await measureViewportState(pageA, '52');
  assert.equal(afterEditorAbandon.loadedCount, 62);
  assert.ok(Math.abs(afterEditorAbandon.targetTop - beforeDetail.targetTop) <= 8, `Anchor drifted after editor abandon: before=${beforeDetail.targetTop}, after=${afterEditorAbandon.targetTop}`);
  assert.equal(afterEditorAbandon.activeElementAdId, '52');

  // Leave Market via browser Back (from Page 3 without scrolling back to top!) -> Home -> Return via home-market-button
  await pageA.goBack();
  await pageA.locator('[data-testid="home-market-button"]').waitFor({ state: 'visible' });
  await pageA.locator('[data-testid="home-market-button"]').click();
  await pageA.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });
  await pageA.waitForTimeout(300);
  const afterLeaveReturn = await measureViewportState(pageA, '52');
  assert.equal(afterLeaveReturn.tab, 'tab-MARKET');
  assert.equal(afterLeaveReturn.loadedCount, 62, 'All 3 loaded pages must be restored on return from Home');
  assert.ok(Math.abs(afterLeaveReturn.scrollY - beforeDetail.scrollY) <= 120, `Scroll position must restore near page 3: before=${beforeDetail.scrollY}, after=${afterLeaveReturn.scrollY}`);

  report.c2.page3Return = { beforeDetail, afterDetailClose, afterEditorAbandon, afterLeaveReturn };
  await capture(pageA, 'C2-01-return-page3-restored', { bloc: 'C2', step: 'Retour page 3 après détail, éditeur et sortie/retour', role: 'A', mode: 'souris' });

  // =========================================================================
  // C1.2 · CATALOG SEARCH, HIDDEN 16TH CARD, FALSE POSITIVE, WISH-ONLY, CUMULATIVE FILTERS, SORTS, PERSONAL TABS
  // =========================================================================
  await pageA.evaluate(() => window.scrollTo(0, 0));
  // 1) Model with zero results (106)
  const searchInput = pageA.locator('#market-model-search');
  await searchInput.click();
  await searchInput.fill('Sans Resultat');
  await pageA.locator('[role="listbox"] button').first().click();
  await pageA.locator('[data-testid="market-empty"]').waitFor({ state: 'visible' });
  const emptyModel106Text = (await pageA.locator('[data-testid="market-empty"]').textContent())?.trim();

  // Check personal tabs are UNAFFECTED by public filter modelId=106 and keep independent sorts!
  await pageA.locator('[data-testid="tab-MY_ADS"]').click();
  await pageA.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });
  await pageA.locator('[data-testid="market-sort"]').selectOption('PRICE_DESC');
  await pageA.waitForTimeout(200);
  const myAdsIds = (await getGridIds(pageA)).map((s) => s.id);
  assert.ok(myAdsIds.includes('5') && myAdsIds.includes('24') && myAdsIds.includes('55') && myAdsIds.includes('62'), `MY_ADS must ignore public filter 106: ${myAdsIds}`);

  await pageA.locator('[data-testid="tab-MY_OFFERS"]').click();
  await pageA.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });
  await pageA.locator('[data-testid="market-sort"]').selectOption('LOT_DESC');
  await pageA.waitForTimeout(200);
  const myOffersIds = (await getGridIds(pageA)).map((s) => s.id);
  assert.ok(myOffersIds.includes('6') && myOffersIds.includes('54'), `MY_OFFERS must ignore public filter 106: ${myOffersIds}`);

  await pageA.locator('[data-testid="tab-FAVORITES"]').click();
  await pageA.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });
  await pageA.locator('[data-testid="market-sort"]').selectOption('TIME_DESC');
  await pageA.waitForTimeout(200);
  const favIds = (await getGridIds(pageA)).map((s) => s.id);
  assert.deepEqual(new Set(favIds), new Set(['1', '4', '52']), `FAVORITES must ignore public filter 106: ${favIds}`);

  // Verify HTTP queries for MY_ADS/MY_OFFERS/FAVORITES never passed modelId
  const personalHttpCalls = httpLog.filter((h) => h.session === 'A' && /tab=(MY_ADS|MY_OFFERS|FAVORITES)/.test(h.path));
  assert.ok(personalHttpCalls.length >= 3);
  for (const call of personalHttpCalls) {
    assert.ok(!call.path.includes('modelId='), `Personal tab query leaked public filter: ${call.path}`);
  }

  // Return to MARKET: filter modelId=106 is still active!
  await pageA.locator('[data-testid="tab-MARKET"]').click();
  await pageA.locator('[data-testid="market-empty"]').waitFor({ state: 'visible' });
  assert.ok((await pageA.locator('[data-testid="selected-model-chip"]').textContent())?.includes('#106'));

  // 2) Wish-only model 105 -> 0 results
  await searchInput.click();
  await searchInput.fill('Souhait Uniquement');
  await pageA.locator('[role="listbox"] button').first().click();
  await pageA.locator('[data-testid="market-empty"]').waitFor({ state: 'visible' });

  // 3) Hidden 16th card model 104 (available) -> finds Ad 4 ONLY!
  // Distinguish reopening of [role="listbox"] while focused from presence of the matching model option.
  await searchInput.click();
  await searchInput.fill('Modele Cache 16e');
  const listboxReopenedWhileFocused = await pageA.locator('[role="listbox"]').isVisible().catch(() => false);
  if (!listboxReopenedWhileFocused) {
    report.c1.searchReopenDefect = 'After selecting a model via @mousedown.prevent, input stays focused and clicking/typing again does NOT reopen [role="listbox"]!';
    if (process.env.MARKET_10C_COLLECT_ALL !== '1') {
      assert.fail(`C1_SEARCH_REOPEN_DEFECT: ${report.c1.searchReopenDefect}`);
    }
    await pageA.locator('h1').click();
    await searchInput.click();
    await searchInput.fill('Modele Cache 16e');
  }
  const model104Option = pageA.locator('[role="listbox"] button', { hasText: 'Modele Cache 16e' });
  const model104OptionVisible = await model104Option.first().isVisible().catch(() => false);
  assert.equal(model104OptionVisible, true, 'Available 16th-card model 104 (Modele Cache 16e) must be present in reopened search listbox');
  await model104Option.first().click();
  await pageA.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });
  const found104 = (await getGridIds(pageA)).map((s) => s.id);
  assert.deepEqual(found104, ['4'], `Hidden 16th card search must find ONLY Ad 4, got ${found104}`);
  // Verify model 104 is indeed hidden outside Ad 4's 3-card preview fan (strictly at position 16)
  const ad4PreviewImgs = await pageA.locator('[data-ad-id="4"] img').evaluateAll((imgs) => imgs.map((i) => i.getAttribute('src') || ''));
  assert.ok(ad4PreviewImgs.every((src) => !src.includes('m=104')), `Model 104 must remain hidden at position 16 outside preview fan: ${ad4PreviewImgs}`);

  // 3b) Distinct negative control: unavailable model 110 (is_available=false) MUST remain excluded from search selector
  await searchInput.click();
  await searchInput.fill('Modele Indisponible');
  assert.equal(await pageA.locator('[role="listbox"]').isVisible(), true, 'Listbox must reopen when typing an unavailable model');
  assert.equal(await pageA.locator('[role="listbox"] button').count(), 0, 'Unavailable model 110 must remain excluded from search selector');
  assert.ok(
    (await pageA.locator('[role="listbox"]').textContent())?.includes('Aucun modèle trouvé dans le catalogue.'),
    'Empty catalog notice expected for unavailable model 110',
  );
  await searchInput.fill('');
  await pageA.keyboard.press('Escape');

  // 4) Reject false positive: Mark Evans (Montagne / model 101) + Prismatic -> Ad 3 (Mark Evans Foil + Axel Blaze Feu Prismatic) MUST NOT match!
  await pageA.locator('[data-testid="reset-filters"]').click();
  await pageA.waitForFunction(() => document.querySelectorAll('[data-testid="market-grid"] [data-ad-id]').length === 24);
  await pageA.locator('[data-testid="toggle-filters"]').click();
  await pageA.locator('[data-testid="filters-panel"]').waitFor({ state: 'visible' });
  await pageA.locator('[data-testid="filters-panel"] button', { hasText: /^Montagne$/ }).click();
  await pageA.locator('[data-testid="filters-panel"] button', { hasText: /^Prismatique$/ }).click();
  await pageA.waitForTimeout(250);
  const markPrismaticIds = (await getGridIds(pageA)).map((s) => s.id);
  assert.ok(!markPrismaticIds.includes('3'), `False positive Ad 3 matched Montagne (Mark Evans) + Prismatic: ${markPrismaticIds}`);
  assert.deepEqual(markPrismaticIds, ['4'], `Only Ad 4 (via card 219 model 104 Mark Evans Montagne + Prismatic) should match: ${markPrismaticIds}`);
  // Also reject Ad 3 when combining model 101 (Gardien Legendaire, Mark Evans) + Prismatic
  await searchInput.click();
  await searchInput.fill('Gardien Legendaire');
  await pageA.locator('[role="listbox"] button', { hasText: 'Gardien Legendaire' }).first().click();
  await pageA.locator('[data-testid="market-empty"]').waitFor({ state: 'visible' });

  // 5) Cumulative filters: Ownership MISSING + Price bounds [100..200] + Sort PRICE_ASC
  await pageA.locator('[data-testid="reset-filters"]').click();
  await pageA.waitForTimeout(200);
  await pageA.locator('[data-testid="filters-panel"] button', { hasText: /^Absentes$/ }).click();
  await pageA.locator('[data-testid="filter-min-price"]').fill('100');
  await pageA.locator('[data-testid="filter-max-price"]').fill('200');
  await pageA.locator('[data-testid="apply-price-bounds"]').click();
  await pageA.locator('[data-testid="market-sort"]').selectOption('PRICE_ASC');
  await pageA.waitForTimeout(250);
  const filteredMissingIds = (await getGridIds(pageA)).map((s) => s.id);
  assert.ok(filteredMissingIds.includes('60'), 'Scheduled auction 60 (model 108 MISSING, price 120) must match');
  assert.ok(!filteredMissingIds.includes('1'), 'Ad 1 (model 101 OWNED) must be excluded by MISSING');
  await capture(pageA, 'C1-02-filters-cumulative-sort', { bloc: 'C1', step: 'Filtres cumulés (Absentes + bornes prix + tri PRICE_ASC)', role: 'A', mode: 'souris' });

  // 6) Late search response ignored in Chrome (delay TRADE by 650ms, switch immediately to AUCTION)
  await pageA.locator('[data-testid="reset-filters"]').click();
  await pageA.waitForTimeout(200);
  delayRule = { match: 'type=TRADE', ms: 650, hits: 0 };
  await pageA.locator('[data-testid="filters-panel"]').getByRole('button', { name: 'Échanges', exact: true }).click();
  await pageA.waitForTimeout(60);
  await pageA.locator('[data-testid="filters-panel"]').getByRole('button', { name: 'Enchères', exact: true }).click();
  await pageA.waitForTimeout(900);
  const afterLateSearchIds = (await getGridIds(pageA)).map((s) => s.id);
  assert.ok(afterLateSearchIds.length > 0 && !afterLateSearchIds.includes('3') && !afterLateSearchIds.includes('4'), `Late TRADE response contaminated AUCTION view: ${afterLateSearchIds}`);
  assert.ok(delayRule.hits >= 1, 'Delayed TRADE request should have been intercepted');
  delayRule = null;

  // Verify sessionStorage account isolation (B has default filters/sort) & fresh context without sessionStorage
  const bSort = await pageB.locator('[data-testid="market-sort"]').inputValue();
  const bResetVisible = await pageB.locator('[data-testid="reset-filters"]').isVisible();
  assert.equal(bSort, 'TIME_ASC', 'Session B sort must be isolated from A');
  assert.equal(bResetVisible, false, 'Session B filters must be isolated from A');

  // Fresh context for A (simulates end of browser session: brand-new empty sessionStorage!)
  const freshCtx = await browser.newContext({ viewport: { width: 1440, height: 900 }, reducedMotion: 'reduce' });
  await freshCtx.addInitScript(({ uid, jwt }) => {
    window.__testAuthSession = { access_token: jwt, user: { id: uid, email: `${uid}@synthetic.local` } };
  }, { uid: idA, jwt: tokenA });
  const freshPage = await freshCtx.newPage();
  await freshPage.goto(`${origin}/inazuma/market`, { waitUntil: 'domcontentloaded' });
  await freshPage.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });
  const freshSort = await freshPage.locator('[data-testid="market-sort"]').inputValue();
  const freshHasReset = await freshPage.locator('[data-testid="reset-filters"]').isVisible();
  assert.equal(freshSort, 'TIME_ASC', 'Fresh context without sessionStorage must reset sort to TIME_ASC');
  assert.equal(freshHasReset, false, 'Fresh context without sessionStorage must reset filters');
  await freshCtx.close();

  report.c1.filtersAndIsolation = {
    emptyModel106Text,
    found104,
    markPrismaticIds,
    filteredMissingIds,
    myAdsIds,
    myOffersIds,
    favIds,
    bIsolated: { bSort, bResetVisible },
    freshSessionReset: { freshSort, freshHasReset },
  };

  // =========================================================================
  // C2.2 · LIVE MUTATIONS FROM SESSION B WHILE A BROWSES (SPONTANEOUS -> VOLUNTARY REFRESH)
  // =========================================================================
  await pageA.locator('[data-testid="reset-filters"]').click();
  await pageA.locator('[data-testid="toggle-filters"]').click(); // close drawer
  await pageA.locator('[data-testid="market-sort"]').selectOption('PRICE_ASC');
  await pageA.waitForTimeout(300);
  const orderBeforeLive = (await getGridIds(pageA)).map((s) => s.id);
  assert.ok(orderBeforeLive.includes('6') && orderBeforeLive.includes('7'), `Expected ads 6 and 7 in PRICE_ASC page 1: ${orderBeforeLive}`);
  const ad6PriceBefore = (await pageA.locator('[data-ad-id="6"] [data-testid="ad-price"]').textContent())?.trim();

  // --- SPONTANEOUS PROPAGATION WINDOW: ZERO forced sync, ZERO synthetic events, ZERO Actualiser! ---
  // 1) Modify price: C bids 999 on Ad 6 (raises price from 120 -> 999, which WOULD move it far down in PRICE_ASC!)
  await controlMutation({ kind: 'bid', actor: 'C', adId: 6, version: 2, amount: 999 });
  // 2) Insert new ad: B publishes new auction (card 350) at price 50 (WOULD appear first in PRICE_ASC!)
  await controlMutation({ kind: 'publish_auction', cardId: 350, price: 50, durationMinutes: 35 });
  // 3) Close ad: B cancels Ad 7!
  await controlMutation({ kind: 'cancel_auction', adId: 7, version: 1 });

  // Wait spontaneously for A's UI to reflect all 3 without any refresh action
  await pageA.waitForFunction(() => {
    const p6 = document.querySelector('[data-ad-id="6"] [data-testid="ad-price"]')?.textContent || '';
    const tomb7 = document.querySelector('[data-neutral-ad-id="7"]');
    const banner = document.querySelector('[data-testid="market-pending-refresh"]');
    return p6.includes('999') && Boolean(tomb7) && Boolean(banner);
  }, { timeout: 8000 });

  const slotsDuringSpontaneous = await getGridIds(pageA);
  const idsDuringSpontaneous = slotsDuringSpontaneous.map((s) => s.id);
  assert.deepEqual(idsDuringSpontaneous, orderBeforeLive, 'Slot order MUST remain 100% stable before voluntary refresh!');
  assert.equal(slotsDuringSpontaneous.find((s) => s.id === '7')?.kind, 'neutral', 'Cancelled Ad 7 must be neutral tombstone');
  const ad6PriceAfter = (await pageA.locator('[data-ad-id="6"] [data-testid="ad-price"]').textContent())?.trim();
  assert.ok(ad6PriceAfter?.includes('999'), `Ad 6 price must update in-place to 999, got ${ad6PriceAfter}`);
  // Clicking tombstone 7 must NOT open detail
  await pageA.locator('[data-neutral-ad-id="7"]').click();
  await pageA.waitForTimeout(150);
  assert.equal(await pageA.locator('[data-testid="market-detail-modal"]').count(), 0, 'Neutral slot must not open detail');

  await capture(pageA, 'C2-02-spontaneous-stable-order-and-tombstone', { bloc: 'C2', step: 'Modification prix in-place + tombe neutre + bandeau discret avant actualisation', role: 'A', mode: 'temps réel spontané' });

  // --- VOLUNTARY REFRESH PHASE ---
  await pageA.locator('[data-testid="market-pending-refresh"] button').click();
  await pageA.waitForFunction(() => !document.querySelector('[data-neutral-ad-id="7"]') && !document.querySelector('[data-testid="market-pending-refresh"]'));
  await pageA.waitForTimeout(200);
  const orderAfterRefresh = (await getGridIds(pageA)).map((s) => s.id);
  assert.equal(orderAfterRefresh[0], '63', `New Ad 63 (price 50) must now be #1 in PRICE_ASC, got ${orderAfterRefresh.slice(0, 5)}`);
  assert.ok(!orderAfterRefresh.includes('7'), 'Cancelled Ad 7 must be gone after refresh');
  assert.ok(!orderAfterRefresh.includes('6') || orderAfterRefresh.indexOf('6') > orderBeforeLive.indexOf('6'), 'Ad 6 (price 999) moved down in PRICE_ASC');
  assert.equal(new Set(orderAfterRefresh).size, orderAfterRefresh.length, 'Zero duplicates after voluntary refresh');

  report.c2.liveMutations = {
    ad6PriceBefore,
    ad6PriceAfter,
    orderBeforeLive: orderBeforeLive.slice(0, 8),
    idsDuringSpontaneous: idsDuringSpontaneous.slice(0, 8),
    orderAfterRefresh: orderAfterRefresh.slice(0, 8),
  };

  // =========================================================================
  // C2.3 · OPEN DETAIL DISAPPEARS (SINGLE NOTICE + NEIGHBOR RETURN) vs PRIVATE DECISION KEPT OPEN
  // =========================================================================
  await pageA.locator('[data-testid="market-sort"]').selectOption('TIME_ASC');
  await pageA.waitForTimeout(250);
  // Load pages 2 & 3 again so we test disappearing detail right on page 3!
  await pageA.locator('[data-testid="market-load-more"]').scrollIntoViewIfNeeded();
  await pageA.waitForFunction(() => document.querySelectorAll('[data-testid="market-grid"] [data-ad-id]').length >= 48);
  await pageA.locator('[data-testid="market-load-more"]').scrollIntoViewIfNeeded();
  await pageA.waitForFunction(() => document.querySelectorAll('[data-testid="market-grid"] [data-ad-id]').length >= 60);

  await pageA.locator('[data-ad-id="53"]').scrollIntoViewIfNeeded();
  await pageA.waitForTimeout(120);
  const beforeDisappear = await measureViewportState(pageA, '53');
  assert.ok(beforeDisappear.neighbors.includes('52'), `Expected 52 as neighbor of 53: ${JSON.stringify(beforeDisappear)}`);

  await pageA.locator('[data-ad-id="53"]').click();
  await pageA.locator('[data-testid="trade-detail-content"]').waitFor({ state: 'visible' });

  // B cancels Ad 53 while A has its detail open!
  await controlMutation({ kind: 'cancel_trade', adId: 53, version: 1 });
  await pageA.locator('[data-testid="market-detail-modal"]').waitFor({ state: 'detached', timeout: 8000 });
  await pageA.locator('[data-testid="market-closed-notice"]').waitFor({ state: 'visible' });
  await pageA.waitForTimeout(200);
  const closedNoticeCount = await pageA.locator('[data-testid="market-closed-notice"]').count();
  assert.equal(closedNoticeCount, 1, 'Exactly ONE closed notice must be displayed');
  const afterDisappear = await measureViewportState(pageA, '52');
  assert.ok(afterDisappear.targetTop !== null && afterDisappear.targetTop >= -200 && afterDisappear.targetTop <= 900, `Returned near surviving neighbor 52: ${JSON.stringify(afterDisappear)}`);
  assert.ok(beforeDisappear.neighbors.includes(afterDisappear.activeElementAdId), `Focus returned to surviving neighbor (${beforeDisappear.neighbors}), got ${afterDisappear.activeElementAdId}`);

  await capture(pageA, 'C2-03-disappear-neighbor-return', { bloc: 'C2', step: 'Fermeture fiche disparue + 1 seule notification + retour sur voisine visible', role: 'A', mode: 'temps réel spontané' });

  // Contrast: Private decision where A retains access (Ad 6: A bids 1050 to lead under reserve? Wait: reserve=500, let's use Ad 1? No, reserve=500, C bid 150! Wait: Ad 6 had reserve=500 and C bid 999 (>=reserve). Let's check Ad 1: starting=100, reserve=500, autoReject=false, C bid 150 -> A bids 200 -> A leads under reserve!)
  await pageA.evaluate(() => window.scrollTo(0, 0));
  await pageA.locator('[data-ad-id="1"]').click();
  await pageA.locator('[data-testid="auction-detail-content"]').waitFor({ state: 'visible' });
  // A bids 200 (under reserve 500, autoReject=false) via UI
  await pageA.locator('[data-testid="bid-amount-input"]').fill('200');
  await pageA.locator('[data-testid="bid-submit-btn"]').click();
  await pageA.waitForFunction(() => document.querySelector('[data-testid="detail-main-price"]')?.textContent?.includes('200'));
  // Dismiss earlier closed notice if still visible
  if (await pageA.locator('[data-testid="market-closed-notice"]').isVisible().catch(() => false)) {
    await pageA.locator('[data-testid="market-closed-notice"] button').click();
  }
  // Advance clock past Ad 1 end_at (+1800s) + sweep -> Ad 1 enters AWAITING_DECISION (private to B seller & A leading bidder!)
  await advanceClock(1805, true);
  await pageA.waitForFunction(() => {
    const modal = document.querySelector('[data-testid="market-detail-modal"]');
    return modal && modal.textContent?.includes('Décision en attente');
  }, { timeout: 8000 });
  assert.equal(await pageA.locator('[data-testid="market-detail-modal"]').isVisible(), true, 'Authorized participant A MUST keep detail open in private AWAITING_DECISION');
  assert.equal(await pageA.locator('[data-testid="market-closed-notice"]').count(), 0, 'ZERO closed notice when retaining access in private decision');

  await capture(pageA, 'C2-04-private-decision-kept-open', { bloc: 'C2', step: 'Décision privée : fiche conservée ouverte et mise à jour en place pour participant habilité', role: 'A', mode: 'temps réel spontané' });

  report.c2.disappearVsDecision = {
    beforeDisappear,
    afterDisappear,
    closedNoticeCount,
    privateDecisionKeptOpen: true,
  };

  assert.equal(pageErrors.length, 0, `Page errors: ${JSON.stringify(pageErrors)}`);
  assert.equal(consoleErrors.length, 0, `Console errors: ${JSON.stringify(consoleErrors)}`);

  writeFileSync(resolve(auditDir, 'c1-c2-proof.json'), JSON.stringify({
    report,
    httpCount: httpLog.length,
    sseCount: sseLog.length,
    imageRequestCount: imageRequests.length,
    visualsIndex,
    httpSample: httpLog.slice(0, 40),
  }, null, 2));

  if (report.c1.lazyDefect || report.c1.searchReopenDefect) {
    console.log('10C_C1_C2_DEFECT=' + JSON.stringify({ lazy: report.c1.lazyDefect, searchReopen: report.c1.searchReopenDefect }));
    process.exit(1);
  }
  console.log('10C_C1_C2_OK');
} finally {
  await sessA.ctx.close().catch(() => {});
  await sessB.ctx.close().catch(() => {});
  await browser.close().catch(() => {});
  await server.close().catch(() => {});
}
