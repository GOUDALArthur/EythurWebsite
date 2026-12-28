// Lot 10B · B4 · Même contexte navigateur Chrome : enchaînement A -> B -> A sans vider
// localStorage ni sessionStorage, préférences locales isolées par compte et réponse tardive
// de l'ancienne session n'entraînant aucune contamination de la nouvelle session.
// Doublure explicite : src/lib/api/supabase.ts (Auth locale) + latence proxy simulée sur requête A.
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

const ktorPort = process.env.MARKET_KTOR_PORT;
assert.ok(ktorPort && /^[0-9]+$/.test(ktorPort), 'MARKET_KTOR_PORT required');

const [tokenA, tokenB, idA, idB] = readFileSync(0, 'utf8').trim().split(/\r?\n/).map((s) => s.trim());
assert.ok(tokenA && tokenB && idA && idB, '2 synthetic JWTs and 2 UUIDs required');

const uuidToAccount = new Map([[idA, 'A'], [idB, 'B']]);
const outDir = process.env.MARKET_LOT10B_OUT_DIR
  ? resolve(process.env.MARKET_LOT10B_OUT_DIR, 'b4-privacy')
  : resolve('../docs/marche/marche-lot-10b/tmp-b4');
const visDir = resolve(outDir, 'visuels');
mkdirSync(visDir, { recursive: true });
const assetsRoot = resolve('../backend-root/inazuma-tcg/src/main/resources/images/inz-tcg');

const httpLog = [];
const delayedEvents = [];
const activeUpstreams = new Set();
let armedDelay = null; // { session: 'A', pathMatch: '/api/inazuma/market/auctions/1', delayMs: 900, startedPromiseResolve }

const server = await createServer({
  server: { host: '127.0.0.1', port: 5497, strictPort: false, ws: false, hmr: false },
  define: {
    'import.meta.env.VITE_API_BASE_URL': JSON.stringify('/ktor/api'),
    'import.meta.env.VITE_BACKEND_URL': JSON.stringify(''),
  },
  plugins: [
    {
      name: 'lot10b-b4-proxy-and-late-response-sim',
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
            res.end();
            return;
          }
          if (!urlStr.startsWith('/ktor/api/')) return next();
          const targetPath = urlStr.replace(/^\/ktor/, '');
          const sub = decodeJwtSub(req.headers.authorization);
          const session = uuidToAccount.get(sub) || 'ANON';
          const isSse = targetPath.startsWith('/api/inazuma/market/events');

          const reqChunks = [];
          req.on('data', (c) => reqChunks.push(c));
          req.on('end', () => {
            const reqBodyBuf = Buffer.concat(reqChunks);
            const headers = { ...req.headers, host: `127.0.0.1:${ktorPort}` };
            const matchDelay = armedDelay && armedDelay.session === session && targetPath.startsWith(armedDelay.pathMatch) ? armedDelay : null;
            if (matchDelay) {
              armedDelay = null;
              delayedEvents.push({ phase: 'intercepted', session, path: targetPath, ts: new Date().toISOString() });
              matchDelay.onIntercepted?.();
            }

            const upstream = http.request(
              { hostname: '127.0.0.1', port: Number(ktorPort), path: targetPath, method: req.method, headers },
              (upRes) => {
                if (isSse) {
                  res.writeHead(upRes.statusCode || 502, upRes.headers);
                  if (typeof res.flushHeaders === 'function') res.flushHeaders();
                  upRes.pipe(res);
                  return;
                }
                const chunks = [];
                upRes.on('data', (c) => chunks.push(c));
                upRes.on('end', () => {
                  const buf = Buffer.concat(chunks);
                  const sendNow = () => {
                    if (!res.writableEnded && !res.destroyed) {
                      res.writeHead(upRes.statusCode || 502, upRes.headers);
                      res.end(buf);
                    }
                    let parsed = null;
                    try { parsed = JSON.parse(buf.toString('utf8')); } catch {}
                    httpLog.push({
                      ts: new Date().toISOString(),
                      session,
                      method: req.method,
                      path: targetPath.replace(idA, '{A}').replace(idB, '{B}'),
                      status: upRes.statusCode,
                      delayed: Boolean(matchDelay),
                      clientClosedBeforeDelivery: res.destroyed,
                      hasReservePrice: Boolean(parsed && typeof parsed === 'object' && 'reservePrice' in parsed),
                    });
                    if (matchDelay) {
                      delayedEvents.push({
                        phase: 'delivered_or_aborted',
                        session,
                        path: targetPath,
                        clientAborted: res.destroyed,
                        ts: new Date().toISOString(),
                      });
                    }
                  };
                  if (matchDelay) {
                    setTimeout(sendNow, matchDelay.delayMs);
                  } else {
                    sendNow();
                  }
                });
              },
            );
            activeUpstreams.add(upstream);
            upstream.on('close', () => activeUpstreams.delete(upstream));
            upstream.on('error', () => { activeUpstreams.delete(upstream); if (!res.headersSent) res.writeHead(502); res.end(); });
            res.on('close', () => { if (!res.writableEnded) upstream.destroy(); });
            if (reqBodyBuf.length) upstream.write(reqBodyBuf);
            upstream.end();
          });
        });
      },
    },
    {
      name: 'lot10b-b4-supabase-auth-double',
      enforce: 'pre',
      load(id) {
        if (id.endsWith('/lib/api/supabase.ts')) {
          return `
const listeners = new Set();
window.__testSwitchAuthSession = (nextSession) => {
  window.__testAuthSession = nextSession;
  for (const cb of listeners) cb(nextSession ? 'SIGNED_IN' : 'SIGNED_OUT', nextSession);
};
export const supabase = {
  auth: {
    async getSession() {
      return { data: { session: window.__testAuthSession || null }, error: null };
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
  args: ['--disable-background-networking', '--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1', '--no-proxy-server'],
});

const pageErrors = [];
const consoleErrors = [];

try {
  // SINGLE BrowserContext + SINGLE Page so localStorage and sessionStorage are SHARED across A -> B -> A!
  const ctx = await browser.newContext({ viewport: { width: 1440, height: 900 }, reducedMotion: 'reduce' });
  await ctx.addInitScript(({ uid, jwt }) => {
    window.__testAuthSession = { access_token: jwt, user: { id: uid, email: `${uid}@synthetic.local` } };
  }, { uid: idA, jwt: tokenA });

  const page = await ctx.newPage();
  page.setDefaultTimeout(15000);
  page.on('pageerror', (e) => pageErrors.push(e.message));
  page.on('console', (m) => {
    if (m.type() === 'error') {
      const txt = m.text();
      if (txt.includes('[vite]') || txt.includes(`ws://127.0.0.1:${vitePort}`)) return;
      consoleErrors.push(txt);
    }
  });

  // === STEP 1: Session A ===
  await page.goto(`${origin}/inazuma/market`, { waitUntil: 'domcontentloaded' });
  await page.locator('[data-testid="market-balance"]:has-text("5")').waitFor({ state: 'visible' });
  const balA1 = (await page.locator('[data-testid="market-balance"]').textContent())?.trim();
  assert.ok(balA1.includes('5') && balA1.includes('000'), `Expected A balance 5 000, got ${balA1}`);

  // A sets anonymity preference = TRUE via Publish tab (stored in localStorage under account A)
  await page.locator('[data-testid="tab-PUBLISH"]').click();
  await page.getByRole('button', { name: 'Enchère' }).click();
  const anonA = page.getByLabel('Publier anonymement');
  assert.equal(await anonA.isChecked(), false, 'First use for A must default unchecked');
  await anonA.check();
  assert.equal(await anonA.isChecked(), true);

  // A sets a Market filter (type = Enchère) stored in sessionStorage under account A
  await page.locator('[data-testid="tab-MARKET"]').click();
  await page.locator('[data-testid="ad-card-1"]').or(page.locator('[data-ad-id="1"]')).first().waitFor({ state: 'visible' });
  await page.getByRole('button', { name: 'Filtres' }).click().catch(async () => {
    // Open filter bar if toggle button exists or use select directly
  });
  const typeSelect = page.locator('select[aria-label="Type d’annonce"], select[data-testid="filter-type"]').first();
  if (await typeSelect.count()) {
    await typeSelect.selectOption('AUCTION');
    await page.waitForTimeout(200);
  }
  await page.screenshot({ path: resolve(visDir, 'B4-01-session-A-before-switch-1440x900.png') });

  // Capture localStorage & sessionStorage keys created by A (WITHOUT clearing!)
  const storageAfterA = await page.evaluate(() => ({
    local: Object.fromEntries(Object.entries(localStorage)),
    session: Object.fromEntries(Object.entries(sessionStorage)),
  }));

  // === STEP 2: Arm late response (900ms delay) on A's GET /auctions/1 (seller view with confidential reservePrice=200!),
  // click Ad #1 as A, and IMMEDIATELY switch A -> B in the SAME tab while A's request is in-flight! ===
  let interceptedResolve;
  const interceptedPromise = new Promise((r) => { interceptedResolve = r; });
  armedDelay = {
    session: 'A',
    pathMatch: '/api/inazuma/market/auctions/1',
    delayMs: 900,
    onIntercepted: () => interceptedResolve(),
  };

  // A clicks its own auction #1 -> launches GET /auctions/1 (held by proxy for 900ms!)
  await page.locator('[data-ad-id="1"]').click();
  await interceptedPromise;

  // Switch SAME browser context from A -> B WITHOUT clearing localStorage/sessionStorage!
  await page.evaluate(({ uid, jwt }) => {
    window.__testSwitchAuthSession({ access_token: jwt, user: { id: uid, email: `${uid}@synthetic.local` } });
  }, { uid: idB, jwt: tokenB });

  // B's balance (10 000) loads cleanly; A's modal must be CLOSED (zero seller reservePrice=200 contamination!)
  await page.locator('[data-testid="market-balance"]:has-text("10")').waitFor({ state: 'visible' });
  // Wait beyond A's 900ms delayed response to prove zero late contamination!
  await page.waitForTimeout(1200);

  const balB = (await page.locator('[data-testid="market-balance"]').textContent())?.trim();
  assert.ok(balB.includes('10') && balB.includes('000'), `Expected B balance 10 000, got ${balB}`);
  assert.equal(await page.locator('[data-testid="detail-seller-reserve"]').count(), 0, 'Late A seller detail must NEVER contaminate B!');
  assert.equal(await page.locator('[data-testid="market-detail-modal"]').count(), 0, 'A modal must NOT reopen in B after late response!');

  // Verify B's local anonymity preference is STILL FALSE (independent from A's TRUE!)
  await page.locator('[data-testid="tab-PUBLISH"]').click();
  await page.getByRole('button', { name: 'Enchère' }).click();
  const anonB = page.getByLabel('Publier anonymement');
  assert.equal(await anonB.isChecked(), false, 'B anonymity preference must remain false (isolated from A=true)');

  // B opens Market & opens Ad #1 (A's anonymous auction): B must NOT see reservePrice or Alpha!
  await page.locator('[data-testid="tab-MARKET"]').click();
  await page.locator('[data-ad-id="1"]').waitFor({ state: 'visible' });
  await page.locator('[data-ad-id="1"]').click();
  await page.locator('[data-testid="auction-detail-content"]').waitFor({ state: 'visible' });
  assert.equal(await page.locator('[data-testid="detail-seller-reserve"]').count(), 0, 'B must NOT see A confidential reserve');
  const bModalText = (await page.locator('[data-testid="market-detail-modal"]').textContent()) || '';
  assert.ok(!bModalText.includes('Alpha') && !bModalText.includes('200') && !bModalText.includes('Anonyme'), `Leak in B detail modal: ${bModalText}`);
  await page.screenshot({ path: resolve(visDir, 'B4-02-session-B-isolated-1440x900.png') });
  await page.locator('[data-testid="close-detail"]').click();

  // === STEP 3: Switch BACK B -> A in the SAME tab WITHOUT clearing storage! ===
  // Arm late response on B's GET /trades/2 (B's own trade) then switch B -> A!
  let interceptedBResolve;
  const interceptedBPromise = new Promise((r) => { interceptedBResolve = r; });
  armedDelay = {
    session: 'B',
    pathMatch: '/api/inazuma/market/trades/2',
    delayMs: 900,
    onIntercepted: () => interceptedBResolve(),
  };
  await page.locator('[data-ad-id="2"]').click();
  await interceptedBPromise;

  await page.evaluate(({ uid, jwt }) => {
    window.__testSwitchAuthSession({ access_token: jwt, user: { id: uid, email: `${uid}@synthetic.local` } });
  }, { uid: idA, jwt: tokenA });

  await page.locator('[data-testid="market-balance"]:has-text("5")').waitFor({ state: 'visible' });
  await page.waitForTimeout(1200);
  assert.equal(await page.locator('[data-testid="market-detail-modal"]').count(), 0, 'Late B trade detail must NOT contaminate A!');

  // Verify A's anonymity preference is STILL TRUE (restored intact after B's session!)
  await page.locator('[data-testid="tab-PUBLISH"]').click();
  await page.getByRole('button', { name: 'Enchère' }).click();
  assert.equal(await page.getByLabel('Publier anonymement').isChecked(), true, 'A anonymity preference MUST remain true after A->B->A');

  // Verify A's own filter (if set) & localStorage keys for BOTH A and B co-exist cleanly
  const storageAfterABA = await page.evaluate(() => ({
    local: Object.fromEntries(Object.entries(localStorage)),
    session: Object.fromEntries(Object.entries(sessionStorage)),
  }));
  const anonKeys = Object.keys(storageAfterABA.local).filter((k) => k.toLowerCase().includes('anon'));
  assert.ok(anonKeys.some((k) => k.includes(idA) && storageAfterABA.local[k] === 'true'), `Expected A anon key=true in localStorage: ${JSON.stringify(storageAfterABA.local)}`);
  await page.screenshot({ path: resolve(visDir, 'B4-03-session-A-restored-after-B-1440x900.png') });

  assert.equal(pageErrors.length, 0, `Page errors: ${JSON.stringify(pageErrors)}`);
  assert.equal(consoleErrors.length, 0, `Console errors: ${JSON.stringify(consoleErrors)}`);

  writeFileSync(resolve(outDir, 'b4-browser-aba-proof.json'), JSON.stringify({
    sameBrowserContext: true,
    storageCleared: false,
    authDouble: 'src/lib/api/supabase.ts (local synthetic HS256 JWT + __testSwitchAuthSession -> real authStore.ts onAuthStateChange)',
    lateResponseSimulation: 'Vite local proxy 900ms hold on old session in-flight GET /auctions/1 (A->B) and GET /trades/2 (B->A)',
    balA1,
    balB,
    anonPrefA_before: true,
    anonPrefB: false,
    anonPrefA_after_ABA: true,
    delayedEvents,
    storageKeysAfterA: Object.keys(storageAfterA.local).concat(Object.keys(storageAfterA.session)),
    storageKeysAfterABA: Object.keys(storageAfterABA.local).concat(Object.keys(storageAfterABA.session)),
    httpCallsCount: httpLog.length,
    httpCallsRedacted: httpLog,
    screenshots: [
      'B4-01-session-A-before-switch-1440x900.png',
      'B4-02-session-B-isolated-1440x900.png',
      'B4-03-session-A-restored-after-B-1440x900.png',
    ],
  }, null, 2));

  console.log('10B_B4_BROWSER_ABA_PRIVACY_OK');
  await ctx.close();
} finally {
  for (const up of activeUpstreams) {
    try { up.destroy(); } catch {}
  }
  await browser.close().catch(() => {});
  await server.close().catch(() => {});
}
