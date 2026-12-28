// Lot 10D · §3.5 Retour avec état non trivial (filtre actif + tri différent du défaut, 3 pages,
// après fermeture de fiche, abandon d’éditeur d’offre et sortie/retour dans la session ; focus décrit séparément).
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
const [tokenA, idA] = stdinLines;
assert.ok(tokenA && idA, 'tokenA + idA required');

const outDir = process.env.MARKET_LOT10D_OUT_DIR
  ? resolve(process.env.MARKET_LOT10D_OUT_DIR)
  : resolve('../docs/marche/marche-lot-10d/tmp-10d');
const visDir = resolve(outDir, 'visuels', '10D');
const auditDir = resolve(outDir, 'audit');
mkdirSync(visDir, { recursive: true });
mkdirSync(auditDir, { recursive: true });

const assetsRoot = resolve('../backend-root/inazuma-tcg/src/main/resources/images/inz-tcg');

const httpLog = [];
const visualsIndex = [];
const pageErrors = [];
const consoleErrors = [];

const server = await createServer({
  server: { host: '127.0.0.1', port: 5498, strictPort: false, ws: false, hmr: false },
  define: {
    'import.meta.env.VITE_API_BASE_URL': JSON.stringify('/ktor/api'),
    'import.meta.env.VITE_BACKEND_URL': JSON.stringify(''),
  },
  plugins: [
    {
      name: 'lot10d-return-proxy',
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
          const isSse = targetPath.startsWith('/api/inazuma/market/events');
          const reqChunks = [];
          req.on('data', (c) => reqChunks.push(c));
          req.on('end', () => {
            const reqBodyBuf = Buffer.concat(reqChunks);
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
                  upRes.pipe(res);
                } else {
                  const chunks = [];
                  upRes.on('data', (c) => { chunks.push(c); res.write(c); });
                  upRes.on('end', () => {
                    res.end();
                    httpLog.push({ method: req.method, path: targetPath, status: upRes.statusCode });
                  });
                }
              },
            );
            upstream.on('error', () => { if (!res.headersSent) res.writeHead(502); res.end(); });
            res.on('close', () => { if (!res.writableEnded) upstream.destroy(); });
            if (reqBodyBuf.length) upstream.write(reqBodyBuf);
            upstream.end();
          });
        });
      },
    },
    {
      name: 'lot10d-return-supabase-stub',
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

const ctx = await browser.newContext({ viewport: { width: 1440, height: 900 }, reducedMotion: 'reduce' });
await ctx.addInitScript(({ uid, jwt }) => {
  window.__testAuthSession = { access_token: jwt, user: { id: uid, email: `${uid}@synthetic.local` } };
}, { uid: idA, jwt: tokenA });
const page = await ctx.newPage();
page.setDefaultTimeout(15000);
page.on('pageerror', (e) => pageErrors.push(e.message));
page.on('console', (m) => {
  if (m.type() === 'error') {
    const t = m.text();
    if (t.includes('[vite]') || t.includes(`ws://127.0.0.1:${vitePort}`)) return;
    consoleErrors.push(t);
  }
});

async function capture(name, step) {
  const file = `${name}-1440x900.png`;
  await page.screenshot({ path: resolve(visDir, file) });
  visualsIndex.push({ file: `10D/${file}`, viewport: '1440x900', bloc: '10D-§3.5', step, role: 'A', mode: 'souris' });
}

async function measureState(targetAdId) {
  return page.evaluate((tid) => {
    const cards = Array.from(document.querySelectorAll('[data-testid="market-grid"] [data-ad-id]'));
    const firstVisible = cards.find((c) => c.getBoundingClientRect().bottom > 0) || null;
    const idx = cards.findIndex((c) => c.getAttribute('data-ad-id') === tid);
    const target = idx >= 0 ? cards[idx] : null;
    const activeTab = document.querySelector('[role="tab"][aria-selected="true"]')?.getAttribute('data-testid') || null;
    const sort = document.querySelector('[data-testid="market-sort"]')?.value || null;
    const activeFilterCount = document.querySelector('[data-testid="reset-filters"]') ? true : false;
    const activeChips = Array.from(document.querySelectorAll('[data-testid="filters-panel"] button[aria-pressed="true"]')).map((b) => b.textContent?.trim());
    return {
      tab: activeTab,
      sort,
      hasActiveFilters: activeFilterCount,
      activeFilterButtons: activeChips,
      loadedCount: cards.length,
      scrollY: Math.round(window.scrollY),
      firstVisibleId: firstVisible?.getAttribute('data-ad-id') || null,
      firstVisibleTop: firstVisible ? Math.round(firstVisible.getBoundingClientRect().top) : null,
      targetId: tid,
      targetTop: target ? Math.round(target.getBoundingClientRect().top) : null,
      neighbors: idx >= 0 ? [
        idx > 0 ? cards[idx - 1].getAttribute('data-ad-id') : null,
        idx + 1 < cards.length ? cards[idx + 1].getAttribute('data-ad-id') : null,
      ] : [],
      focusObserved: {
        activeElementTag: document.activeElement?.tagName || null,
        activeElementAdId: document.activeElement?.getAttribute?.('data-ad-id') || null,
      },
    };
  }, targetAdId);
}

try {
  await page.goto(`${origin}/inazuma/home`, { waitUntil: 'domcontentloaded' });
  await page.locator('[data-testid="home-market-button"]').click();
  await page.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });

  // Activate NON-TRIVIAL state: filters (Échanges + Foil) AND non-default sort (TIME_DESC)!
  await page.locator('[data-testid="toggle-filters"]').click();
  await page.locator('[data-testid="filters-panel"]').waitFor({ state: 'visible' });
  await page.locator('[data-testid="filters-panel"]').getByRole('button', { name: 'Échanges', exact: true }).click();
  await page.locator('[data-testid="filters-panel"]').getByRole('button', { name: 'Foil', exact: true }).click();
  await page.locator('[data-testid="market-sort"]').selectOption('TIME_DESC');
  await page.locator('[data-testid="toggle-filters"]').click(); // close filter drawer so browsing & return share identical layout
  await page.waitForTimeout(350);

  // Verify 3 filtered pages (24 -> 48 -> 56, excluding the 10 non-matching auctions/non-foil trades!)
  const p1 = await page.locator('[data-testid="market-grid"] [data-ad-id]').count();
  assert.equal(p1, 24, `Expected 24 filtered ads on page 1, got ${p1}`);
  await page.locator('[data-testid="market-load-more"]').scrollIntoViewIfNeeded();
  await page.waitForFunction(() => document.querySelectorAll('[data-testid="market-grid"] [data-ad-id]').length >= 48);
  await page.locator('[data-testid="market-load-more"]').scrollIntoViewIfNeeded();
  await page.waitForFunction(() => document.querySelectorAll('[data-testid="market-grid"] [data-ad-id]').length >= 56);
  await page.locator('[data-testid="market-end-of-list"]').waitFor({ state: 'visible' });

  const allFilteredIds = await page.evaluate(() =>
    Array.from(document.querySelectorAll('[data-testid="market-grid"] [data-ad-id]')).map((el) => el.getAttribute('data-ad-id')),
  );
  assert.equal(allFilteredIds.length, 56, `Expected 56 filtered Foil Trades across 3 pages, got ${allFilteredIds.length}`);
  // Pick a target on page 3 (index 51 -> 52nd filtered card!)
  const targetId = allFilteredIds[51];
  const expectedNeighbors = [allFilteredIds[50], allFilteredIds[52]];

  const targetLoc = page.locator(`[data-ad-id="${targetId}"]`);
  await targetLoc.scrollIntoViewIfNeeded();
  await page.evaluate((tid) => {
    const el = document.querySelector(`[data-ad-id="${tid}"]`);
    if (el) window.scrollBy(0, el.getBoundingClientRect().top - 260);
  }, targetId);
  await page.waitForTimeout(150);

  const baseline = await measureState(targetId);
  assert.equal(baseline.tab, 'tab-MARKET');
  assert.equal(baseline.sort, 'TIME_DESC');
  assert.equal(baseline.hasActiveFilters, true);
  assert.equal(baseline.loadedCount, 56);
  assert.deepEqual(baseline.neighbors, expectedNeighbors);

  // 1) Open detail -> close detail
  await targetLoc.click();
  await page.locator('[data-testid="trade-detail-content"]').waitFor({ state: 'visible' });
  await page.locator('[data-testid="close-detail"]').click();
  await page.locator('[data-testid="market-detail-modal"]').waitFor({ state: 'detached' });
  await page.waitForTimeout(150);
  const afterClose = await measureState(targetId);
  assert.equal(afterClose.tab, baseline.tab);
  assert.equal(afterClose.sort, 'TIME_DESC');
  assert.equal(afterClose.hasActiveFilters, true);
  assert.equal(afterClose.loadedCount, 56);
  assert.deepEqual(afterClose.neighbors, baseline.neighbors);
  assert.ok(Math.abs(afterClose.targetTop - baseline.targetTop) <= 8, `Anchor drift after close: ${baseline.targetTop} -> ${afterClose.targetTop}`);
  assert.equal(afterClose.focusObserved.activeElementAdId, targetId, 'Focus returned to target card after detail close');
  await capture('D08-nontrivial-return-after-close', 'Retour page 3 après fermeture (filtres Échanges+Foil + tri TIME_DESC)');

  // 2) Open detail -> enter offer editor -> abandon -> close detail
  await targetLoc.click();
  await page.locator('[data-testid="trade-offer-toggle-btn"]').click();
  await page.locator('[data-testid="trade-offer-editor"]').waitFor({ state: 'visible' });
  const postsBeforeAbandon = httpLog.filter((h) => h.method === 'POST').length;
  await page.locator('[data-testid="trade-offer-toggle-btn"]').click();
  await page.locator('[data-testid="trade-offer-editor"]').waitFor({ state: 'detached' });
  assert.equal(httpLog.filter((h) => h.method === 'POST').length, postsBeforeAbandon, 'Zero POST on editor abandon');
  await page.locator('[data-testid="close-detail"]').click();
  await page.locator('[data-testid="market-detail-modal"]').waitFor({ state: 'detached' });
  await page.waitForTimeout(150);
  const afterAbandon = await measureState(targetId);
  assert.equal(afterAbandon.tab, baseline.tab);
  assert.equal(afterAbandon.sort, 'TIME_DESC');
  assert.equal(afterAbandon.hasActiveFilters, true);
  assert.equal(afterAbandon.loadedCount, 56);
  assert.deepEqual(afterAbandon.neighbors, baseline.neighbors);
  assert.ok(Math.abs(afterAbandon.targetTop - baseline.targetTop) <= 8, `Anchor drift after abandon: ${baseline.targetTop} -> ${afterAbandon.targetTop}`);
  assert.equal(afterAbandon.focusObserved.activeElementAdId, targetId, 'Focus returned to target card after editor abandon');

  // 3) Leave Market (Home) -> Return to Market within same session (NO focus obligation after leaving module!)
  await page.goBack();
  await page.locator('[data-testid="home-market-button"]').waitFor({ state: 'visible' });
  await page.locator('[data-testid="home-market-button"]').click();
  await page.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });
  await page.waitForTimeout(350);
  const afterLeaveReturn = await measureState(targetId);
  assert.equal(afterLeaveReturn.tab, 'tab-MARKET');
  assert.equal(afterLeaveReturn.sort, 'TIME_DESC', 'Custom sort TIME_DESC must be restored after leave/return');
  assert.equal(afterLeaveReturn.hasActiveFilters, true, 'Active filters must be restored after leave/return');
  assert.equal(afterLeaveReturn.loadedCount, 56, 'All 3 filtered pages (56 ads) must be restored after leave/return');
  assert.deepEqual(afterLeaveReturn.neighbors, baseline.neighbors, 'Neighbors must match after leave/return');
  assert.ok(Math.abs(afterLeaveReturn.scrollY - baseline.scrollY) <= 120, `ScrollY drift after leave/return: ${baseline.scrollY} -> ${afterLeaveReturn.scrollY}`);
  assert.ok(afterLeaveReturn.targetTop !== null && Math.abs(afterLeaveReturn.targetTop - baseline.targetTop) <= 120, `Target top drift after leave/return: ${baseline.targetTop} -> ${afterLeaveReturn.targetTop}`);
  await capture('D09-nontrivial-return-after-leave-return', 'Retour page 3 après sortie accueil et réentrée (filtres Échanges+Foil + tri TIME_DESC)');

  // Check filters persisted in sessionStorage (and still checked when drawer is opened)
  await page.locator('[data-testid="toggle-filters"]').click();
  await page.locator('[data-testid="filters-panel"]').waitFor({ state: 'visible' });
  const restoredFilterButtons = await page.evaluate(() =>
    Array.from(document.querySelectorAll('[data-testid="filters-panel"] button[aria-pressed="true"]')).map((b) => b.textContent?.trim()),
  );
  assert.ok(restoredFilterButtons.includes('Échanges') && restoredFilterButtons.includes('Foil'), `Restored filter buttons mismatch: ${JSON.stringify(restoredFilterButtons)}`);

  assert.equal(pageErrors.length, 0, `Page errors: ${JSON.stringify(pageErrors)}`);
  assert.equal(consoleErrors.length, 0, `Console errors: ${JSON.stringify(consoleErrors)}`);

  writeFileSync(resolve(auditDir, 'd02-nontrivial-return-proof.json'), JSON.stringify({
    filters: ['type=TRADE', 'isFoil=true'],
    sort: 'TIME_DESC',
    targetId,
    baseline,
    afterClose,
    afterAbandon,
    afterLeaveReturn,
    restoredFilterButtons,
    visualsIndex,
  }, null, 2));

  console.log('10D_NONTRIVIAL_RETURN_OK');
} finally {
  await ctx.close().catch(() => {});
  await browser.close().catch(() => {});
  await server.close().catch(() => {});
}
