// Complément local lot 11A · C02-02 · Preuve navigateur Chrome réel -> Ktor réel -> PostgreSQL jetable
// Couvre §4.6 : routes directes (/inazuma/market, /inazuma/boosters, /inazuma/collection/me),
// authentification tardive, navigation interne sans POST redondant, rechargement, déconnexion/reconnexion,
// indisponibilité temporaire + reprise, bascule A -> B -> A avec réponse tardive ignorée,
// et non-masquage d'un échec de lecture ultérieur après initialisation réussie.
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

const lines = readFileSync(0, 'utf8').trim().split(/\r?\n/).map((s) => s.trim());
assert.equal(lines.length, 8, '8 token|uuid pairs required');
const accounts = lines.map((line) => {
  const [token, id] = line.split('|');
  return { token, id };
});
const [uMarket, uBoosters, uCollection, uLate, uRetry, uSwitchA, uSwitchB, uFailRead] = accounts;
const uuidToLabel = new Map([
  [uMarket.id, 'uMarket'],
  [uBoosters.id, 'uBoosters'],
  [uCollection.id, 'uCollection'],
  [uLate.id, 'uLate'],
  [uRetry.id, 'uRetry'],
  [uSwitchA.id, 'uSwitchA'],
  [uSwitchB.id, 'uSwitchB'],
  [uFailRead.id, 'uFailRead'],
]);

const outDir = process.env.MARKET_PROFILE_OUT_DIR
  ? resolve(process.env.MARKET_PROFILE_OUT_DIR)
  : resolve('../docs/marche/marche-lot-11a/tmp-profil');
mkdirSync(outDir, { recursive: true });

const assetsRoot = resolve('../backend-root/inazuma-tcg/src/main/resources/images/inz-tcg');

const httpLog = [];
const pageErrors = [];
const consoleErrors = [];
const activeUpstreams = new Set();
let seqCounter = 0;

// Controlled proxy fault/delay hooks for scenarios 7, 8, 9
const proxyHooks = {
  failInitOnceFor: new Set([uRetry.id]),
  delayInitOnceFor: new Map(), // userId -> { promise, onIntercepted }
  failBalanceFor: new Set([uFailRead.id]),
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

function sanitizePath(p) {
  let out = p;
  for (const [uid, label] of uuidToLabel.entries()) {
    out = out.split(uid).join(`{${label}}`);
  }
  return out;
}

const server = await createServer({
  server: { host: '127.0.0.1', port: 5495, strictPort: false, ws: false, hmr: false },
  define: {
    'import.meta.env.VITE_API_BASE_URL': JSON.stringify('/ktor/api'),
    'import.meta.env.VITE_BACKEND_URL': JSON.stringify(''),
  },
  plugins: [
    {
      name: 'profile-init-real-ktor-proxy',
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
          const session = uuidToLabel.get(sub) || 'ANON';
          const isSse = targetPath.startsWith('/api/inazuma/market/events');
          const startSeq = ++seqCounter;
          const startedAt = new Date().toISOString();

          const reqChunks = [];
          req.on('data', (c) => reqChunks.push(c));
          req.on('end', () => {
            const reqBodyBuf = Buffer.concat(reqChunks);

            // Controlled 503 on first POST /initialize for uRetry
            if (req.method === 'POST' && targetPath === '/api/inazuma/users/me/initialize' && proxyHooks.failInitOnceFor.has(sub)) {
              proxyHooks.failInitOnceFor.delete(sub);
              const payload = JSON.stringify({ error: 'Indisponibilité temporaire simulée' });
              res.writeHead(503, { 'Content-Type': 'application/json' });
              res.end(payload);
              httpLog.push({ startSeq, endSeq: ++seqCounter, startedAt, session, method: req.method, path: sanitizePath(targetPath), status: 503, simulatedFault: true });
              return;
            }

            // Controlled 500 on GET /market/balance for uFailRead AFTER init succeeded
            if (req.method === 'GET' && targetPath === '/api/inazuma/market/balance' && proxyHooks.failBalanceFor.has(sub)) {
              const payload = JSON.stringify({ error: 'Erreur lecture solde simulée' });
              res.writeHead(500, { 'Content-Type': 'application/json' });
              res.end(payload);
              httpLog.push({ startSeq, endSeq: ++seqCounter, startedAt, session, method: req.method, path: sanitizePath(targetPath), status: 500, simulatedFault: true });
              return;
            }

            // Controlled delay on POST /initialize for uSwitchA (late response test)
            const delayHook = (req.method === 'POST' && targetPath === '/api/inazuma/users/me/initialize')
              ? proxyHooks.delayInitOnceFor.get(sub)
              : null;
            if (delayHook) {
              proxyHooks.delayInitOnceFor.delete(sub);
              delayHook.onIntercepted();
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
                if (isSse) {
                  httpLog.push({ startSeq, endSeq: ++seqCounter, startedAt, session, method: req.method, path: sanitizePath(targetPath), status: upRes.statusCode || 502, isSse: true });
                  res.writeHead(upRes.statusCode || 502, upRes.headers);
                  if (typeof res.flushHeaders === 'function') res.flushHeaders();
                  upRes.pipe(res);
                  req.on('close', () => { upstream.destroy(); upRes.destroy(); });
                  return;
                }
                const chunks = [];
                upRes.on('data', (c) => chunks.push(c));
                upRes.on('end', () => {
                  const buf = Buffer.concat(chunks);
                  const finish = () => {
                    if (!res.writableEnded && !res.destroyed) {
                      res.writeHead(upRes.statusCode || 502, upRes.headers);
                      res.end(buf);
                    }
                    let createdFlag;
                    if (targetPath === '/api/inazuma/users/me/initialize') {
                      try { createdFlag = JSON.parse(buf.toString('utf8')).created; } catch {}
                    }
                    httpLog.push({
                      startSeq,
                      endSeq: ++seqCounter,
                      startedAt,
                      session,
                      method: req.method,
                      path: sanitizePath(targetPath),
                      status: upRes.statusCode || 502,
                      ...(createdFlag !== undefined ? { created: createdFlag } : {}),
                    });
                  };
                  if (delayHook) {
                    delayHook.promise.then(finish);
                  } else {
                    finish();
                  }
                });
              },
            );
            activeUpstreams.add(upstream);
            upstream.on('close', () => activeUpstreams.delete(upstream));
            upstream.on('error', (err) => {
              activeUpstreams.delete(upstream);
              if (!res.headersSent) res.writeHead(502);
              res.end(String(err));
            });
            if (reqBodyBuf.length) upstream.write(reqBodyBuf);
            upstream.end();
          });
        });
      },
      enforce: 'pre',
      resolveId(id) {
        if (id.endsWith('/lib/api/supabase') || id.endsWith('/lib/api/supabase.ts') || id === '@/lib/api/supabase' || id === './supabase.ts' || id === './supabase') {
          return '\0profile-supabase-stub';
        }
        return null;
      },
      load(id) {
        if (id === '\0profile-supabase-stub') {
          return `
const listeners = new Set();
function currentSession() {
  const raw = window.sessionStorage.getItem('__test_profile_session');
  if (!raw) return null;
  try { return JSON.parse(raw); } catch { return null; }
}
window.__switchTestSession = (sess) => {
  if (sess) window.sessionStorage.setItem('__test_profile_session', JSON.stringify(sess));
  else window.sessionStorage.removeItem('__test_profile_session');
  for (const cb of listeners) cb(sess ? 'SIGNED_IN' : 'SIGNED_OUT', sess);
};
export const supabase = {
  auth: {
    async getSession() {
      const delayMs = Number(window.sessionStorage.getItem('__test_session_delay_ms') || '0');
      if (delayMs > 0) {
        window.sessionStorage.removeItem('__test_session_delay_ms');
        await new Promise((r) => setTimeout(r, delayMs));
      }
      return { data: { session: currentSession() }, error: null };
    },
    onAuthStateChange(cb) {
      listeners.add(cb);
      return { data: { subscription: { unsubscribe: () => listeners.delete(cb) } } };
    },
    async signOut() {
      window.__switchTestSession(null);
      return { error: null };
    },
  },
};
`;
        }
        return null;
      },
    },
  ],
});

await server.listen();
const vitePort = server.config.server.port;
const baseUrl = `http://127.0.0.1:${vitePort}`;

const launchArgs = [
  '--disable-background-networking',
  '--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1',
  '--no-proxy-server',
];
let browser;
let browserChannel = 'chrome';
try {
  browser = await chromium.launch({ channel: 'chrome', args: launchArgs });
} catch {
  browserChannel = 'msedge';
  browser = await chromium.launch({ channel: 'msedge', args: launchArgs });
}
const browserVersion = browser.version();

async function getProfileSnapshot(userId) {
  const res = await fetch(`http://127.0.0.1:${ktorPort}/test-control/profile-snapshot?userId=${userId}`);
  assert.equal(res.status, 200);
  return res.json();
}

function makeSession(acc) {
  return { access_token: acc.token, user: { id: acc.id, email: `${uuidToLabel.get(acc.id)}@local.test` } };
}

async function openContextWithSession(acc, opts = {}) {
  const ctx = await browser.newContext({ viewport: { width: 1280, height: 800 } });
  const page = await ctx.newPage();
  page.on('pageerror', (e) => pageErrors.push(String(e)));
  page.on('console', (msg) => {
    if (msg.type() === 'error') consoleErrors.push(msg.text());
  });
  await page.addInitScript(({ sess, delayMs }) => {
    if (sess) window.sessionStorage.setItem('__test_profile_session', JSON.stringify(sess));
    else window.sessionStorage.removeItem('__test_profile_session');
    if (delayMs) window.sessionStorage.setItem('__test_session_delay_ms', String(delayMs));
  }, { sess: acc ? makeSession(acc) : null, delayMs: opts.delayMs || 0 });
  return { ctx, page };
}

const proof = { scenarios: {} };

try {
  // -------------------------------------------------------------------------
  // 1) Direct route /inazuma/market (new user uMarket) + internal nav + reload + reconnect
  // -------------------------------------------------------------------------
  {
    const { ctx, page } = await openContextWithSession(uMarket);
    await page.goto(`${baseUrl}/inazuma/market`);
    await page.waitForSelector('[data-testid="market-balance"]');
    const balText = (await page.locator('[data-testid="market-balance"]').innerText()).replace(/\s+/g, ' ').trim();
    assert.ok(balText.includes('2') && balText.includes('000'), `Expected 2 000 displayed on Market, got "${balText}"`);

    const calls = httpLog.filter((h) => h.session === 'uMarket');
    const initCall = calls.find((h) => h.method === 'POST' && h.path === '/api/inazuma/users/me/initialize');
    assert.ok(initCall && initCall.status === 200 && initCall.created === true, `Expected created=true init call: ${JSON.stringify(calls)}`);
    const profileDependent = calls.filter((h) =>
      h.path === '/api/inazuma/market/balance' ||
      h.path === '/api/inazuma/market/alerts' ||
      h.path === '/api/inazuma/market/events' ||
      h.path.endsWith('/data')
    );
    assert.ok(profileDependent.length >= 2, 'Expected profile-dependent reads after init');
    for (const dep of profileDependent) {
      assert.ok(
        dep.startSeq > initCall.endSeq,
        `Premature profile-dependent read ${dep.path} (startSeq=${dep.startSeq}) before init finished (endSeq=${initCall.endSeq})`
      );
    }

    // Internal navigation across tabs & module routes must NOT re-POST /initialize
    const initCountBeforeNav = httpLog.filter((h) => h.session === 'uMarket' && h.path === '/api/inazuma/users/me/initialize').length;
    await page.click('[data-testid="tab-MY_ADS"]');
    await page.click('[data-testid="tab-MARKET"]');
    // Navigate via SPA router links/buttons: Market -> Home -> Boosters -> Home -> Market
    await page.locator('button[aria-label*="accueil"]').first().click();
    await page.waitForSelector('[data-testid="home-market-button"]');
    await page.locator('a[href="/inazuma/boosters"], .shop-navigation').first().click();
    await page.waitForFunction(() => document.body.innerText.includes('2000'));
    await page.locator('button[aria-label*="accueil"]').first().click();
    await page.waitForSelector('[data-testid="home-market-button"]');
    await page.click('[data-testid="home-market-button"]');
    await page.waitForSelector('[data-testid="market-balance"]');
    const initCountAfterNav = httpLog.filter((h) => h.session === 'uMarket' && h.path === '/api/inazuma/users/me/initialize').length;
    assert.equal(initCountAfterNav, initCountBeforeNav, 'Internal navigation & tab switches must trigger ZERO extra POST /initialize');

    const snapBeforeReload = await getProfileSnapshot(uMarket.id);
    assert.equal(snapBeforeReload.gold, 2000);

    // Reload on /inazuma/market -> 1 idempotent POST (created=false), balance & createdAt unchanged
    await page.reload();
    await page.waitForSelector('[data-testid="market-balance"]');
    const balReload = (await page.locator('[data-testid="market-balance"]').innerText()).replace(/\s+/g, ' ').trim();
    assert.ok(balReload.includes('2') && balReload.includes('000'), `Unexpected balance after reload: "${balReload}"`);
    const snapAfterReload = await getProfileSnapshot(uMarket.id);
    assert.deepEqual(snapAfterReload, snapBeforeReload, 'Reload must not alter balance or createdAt');

    // Logout then reconnect -> 1 idempotent POST (created=false), balance & createdAt unchanged
    await page.evaluate(() => window.__switchTestSession(null));
    await page.waitForSelector('[data-testid="market-unauthenticated"]');
    await page.evaluate((sess) => window.__switchTestSession(sess), makeSession(uMarket));
    await page.waitForSelector('[data-testid="market-balance"]');
    const snapAfterReconnect = await getProfileSnapshot(uMarket.id);
    assert.deepEqual(snapAfterReconnect, snapBeforeReload, 'Reconnect must not alter balance or createdAt');

    proof.scenarios.directMarketAndNavReloadReconnect = {
      displayedBalance: balText,
      initEndSeq: initCall.endSeq,
      firstDependentStartSeq: Math.min(...profileDependent.map((d) => d.startSeq)),
      initCallsBeforeNav: initCountBeforeNav,
      initCallsAfterNav: initCountAfterNav,
      totalInitCallsAfterReloadAndReconnect: httpLog.filter((h) => h.session === 'uMarket' && h.path === '/api/inazuma/users/me/initialize').length,
      sqlSnapshot: snapAfterReconnect,
    };
    await ctx.close();
  }

  // -------------------------------------------------------------------------
  // 2) Direct route /inazuma/boosters (new user uBoosters)
  // -------------------------------------------------------------------------
  {
    const { ctx, page } = await openContextWithSession(uBoosters);
    await page.goto(`${baseUrl}/inazuma/boosters`);
    await page.waitForFunction(() => document.body.innerText.includes('2000'));
    const calls = httpLog.filter((h) => h.session === 'uBoosters');
    const initCall = calls.find((h) => h.method === 'POST' && h.path === '/api/inazuma/users/me/initialize');
    const dataCall = calls.find((h) => h.method === 'GET' && h.path.endsWith('/data'));
    assert.ok(initCall && initCall.status === 200 && initCall.created === true);
    assert.ok(dataCall && dataCall.status === 200);
    assert.ok(dataCall.startSeq > initCall.endSeq, `GET /data started (${dataCall.startSeq}) before POST /initialize finished (${initCall.endSeq})`);
    proof.scenarios.directBoosters = { initEndSeq: initCall.endSeq, dataStartSeq: dataCall.startSeq, sql: await getProfileSnapshot(uBoosters.id) };
    await ctx.close();
  }

  // -------------------------------------------------------------------------
  // 3) Direct route /inazuma/collection/me (new user uCollection)
  // -------------------------------------------------------------------------
  {
    const { ctx, page } = await openContextWithSession(uCollection);
    await page.goto(`${baseUrl}/inazuma/collection/me`);
    for (let i = 0; i < 60; i++) {
      if (httpLog.some((h) => h.session === 'uCollection' && h.path === '/api/inazuma/users/me/initialize' && h.status === 200)) break;
      await page.waitForTimeout(100);
    }
    const calls = httpLog.filter((h) => h.session === 'uCollection');
    const initCall = calls.find((h) => h.method === 'POST' && h.path === '/api/inazuma/users/me/initialize');
    assert.ok(initCall && initCall.status === 200 && initCall.created === true);
    const snap = await getProfileSnapshot(uCollection.id);
    assert.equal(snap.gold, 2000);
    proof.scenarios.directCollection = { initEndSeq: initCall.endSeq, sql: snap };
    await ctx.close();
  }

  // -------------------------------------------------------------------------
  // 4) Late authentication on direct route /inazuma/boosters (uLate)
  // -------------------------------------------------------------------------
  {
    // Start with delayed getSession (350ms) so session arrives late
    const { ctx, page } = await openContextWithSession(uLate, { delayMs: 350 });
    await page.goto(`${baseUrl}/inazuma/boosters`);
    await page.waitForFunction(() => document.body.innerText.includes('2000'));
    const calls = httpLog.filter((h) => h.session === 'uLate');
    const initCall = calls.find((h) => h.method === 'POST' && h.path === '/api/inazuma/users/me/initialize');
    const dataCall = calls.find((h) => h.method === 'GET' && h.path.endsWith('/data'));
    assert.ok(initCall && initCall.status === 200 && initCall.created === true);
    assert.ok(dataCall && dataCall.status === 200 && dataCall.startSeq > initCall.endSeq);
    const anonCalls = httpLog.filter((h) => h.session === 'ANON');
    assert.equal(anonCalls.length, 0, `Late auth must fire ZERO anonymous requests, got ${JSON.stringify(anonCalls)}`);
    proof.scenarios.lateAuthBoosters = { initEndSeq: initCall.endSeq, dataStartSeq: dataCall.startSeq, anonCalls: anonCalls.length, sql: await getProfileSnapshot(uLate.id) };
    await ctx.close();
  }

  // -------------------------------------------------------------------------
  // 5) Temporary unavailability (503 on first POST /initialize) -> sober error, NO loop, NO fake balance, manual retry succeeds
  // -------------------------------------------------------------------------
  {
    const { ctx, page } = await openContextWithSession(uRetry);
    await page.goto(`${baseUrl}/inazuma/market`);
    await page.waitForSelector('[data-testid="inazuma-profile-init-error"]');
    assert.equal(await page.locator('[data-testid="market-balance"]').count(), 0, 'Must NOT render fake balance on init error');

    // Wait 600ms to prove there is NO automatic retry loop and NO premature GET /balance
    await page.waitForTimeout(600);
    const callsWhileError = httpLog.filter((h) => h.session === 'uRetry');
    assert.equal(callsWhileError.length, 1, `Expected exactly 1 failed POST and 0 loops/GETs, got ${JSON.stringify(callsWhileError)}`);
    assert.equal(callsWhileError[0].status, 503);

    // Click explicit "Réessayer" button -> succeeds and mounts Market with real 2 000 balance
    await page.click('[data-testid="inazuma-profile-init-retry"]');
    await page.waitForSelector('[data-testid="market-balance"]');
    const balText = (await page.locator('[data-testid="market-balance"]').innerText()).replace(/\s+/g, ' ').trim();
    assert.ok(balText.includes('2') && balText.includes('000'), `Expected 2 000 after retry, got "${balText}"`);
    const snap = await getProfileSnapshot(uRetry.id);
    assert.equal(snap.gold, 2000);
    proof.scenarios.temporaryErrorAndRetry = { callsDuringError: callsWhileError.length, displayedAfterRetry: balText, sql: snap };
    await ctx.close();
  }

  // -------------------------------------------------------------------------
  // 6) Account switch A -> B -> A with delayed/late POST /initialize response from A
  // -------------------------------------------------------------------------
  {
    let releaseA;
    let interceptedA;
    const interceptedPromise = new Promise((r) => { interceptedA = r; });
    const releasePromise = new Promise((r) => { releaseA = r; });
    proxyHooks.delayInitOnceFor.set(uSwitchA.id, { promise: releasePromise, onIntercepted: interceptedA });

    const { ctx, page } = await openContextWithSession(uSwitchA);
    await page.goto(`${baseUrl}/inazuma/market`);
    await interceptedPromise;
    // Immediately switch to pre-existing account B (777 golds) while A's init response is still in flight
    await page.evaluate((sess) => window.__switchTestSession(sess), makeSession(uSwitchB));
    // Release A's late response while B is active
    releaseA();
    await page.waitForSelector('[data-testid="market-balance"]');
    const balB = (await page.locator('[data-testid="market-balance"]').innerText()).replace(/\s+/g, ' ').trim();
    assert.ok(balB.includes('777'), `Expected B balance 777 without contamination from late A, got "${balB}"`);

    // Switch back to A -> loads A's own balance (2 000)
    await page.evaluate((sess) => window.__switchTestSession(sess), makeSession(uSwitchA));
    await page.waitForFunction(() => {
      const el = document.querySelector('[data-testid="market-balance"]');
      return el && el.textContent && el.textContent.includes('2') && el.textContent.includes('000');
    });
    const balA = (await page.locator('[data-testid="market-balance"]').innerText()).replace(/\s+/g, ' ').trim();
    proof.scenarios.accountSwitchLateResponse = {
      displayedB: balB,
      displayedBackA: balA,
      sqlA: await getProfileSnapshot(uSwitchA.id),
      sqlB: await getProfileSnapshot(uSwitchB.id),
    };
    await ctx.close();
  }

  // -------------------------------------------------------------------------
  // 7) Successful initialization must NOT mask subsequent GET /market/balance 500 failure
  // -------------------------------------------------------------------------
  {
    const { ctx, page } = await openContextWithSession(uFailRead);
    await page.goto(`${baseUrl}/inazuma/market`);
    await page.waitForFunction(() => document.body.innerText.includes('Solde indisponible'));
    assert.equal(await page.locator('[data-testid="market-balance"]').count(), 0, 'Init success must NOT display fake balance when GET /balance fails');
    const calls = httpLog.filter((h) => h.session === 'uFailRead');
    const initCall = calls.find((h) => h.path === '/api/inazuma/users/me/initialize');
    const balCall = calls.find((h) => h.path === '/api/inazuma/market/balance');
    assert.ok(initCall && initCall.status === 200);
    assert.ok(balCall && balCall.status === 500 && balCall.startSeq > initCall.endSeq);
    proof.scenarios.postInitReadFailureNotMasked = {
      initStatus: initCall.status,
      balanceStatus: balCall.status,
      balanceHidden: true,
      sql: await getProfileSnapshot(uFailRead.id),
    };
    await ctx.close();
  }

  assert.deepEqual(pageErrors, [], `Unexpected page errors: ${JSON.stringify(pageErrors)}`);
  proof.browser = { channel: browserChannel, version: browserVersion };
  proof.httpTimeline = httpLog;
  proof.pageErrors = pageErrors;
  writeFileSync(resolve(outDir, 'profile-init-browser-proof.json'), JSON.stringify(proof, null, 2), 'utf8');
  console.log('PROFILE_INIT_BROWSER_OK', JSON.stringify({
    browser: proof.browser,
    scenariosPassed: Object.keys(proof.scenarios).length,
    totalHttpCalls: httpLog.length,
  }));
} finally {
  await browser.close();
  for (const u of activeUpstreams) u.destroy();
  server.httpServer?.closeAllConnections?.();
  await server.close();
}
