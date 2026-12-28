// Shared harness for Reprise 10A continuous integrated journeys (V · Auction & E · Trade).
// Boots the REAL unmodified Vue application (index.html -> main.ts -> App.vue -> router ->
// authStore -> api.ts -> apiStream.ts -> InazumaLayout -> Home -> Market -> Collection).
// The ONLY frontend stub is src/lib/api/supabase.ts providing the local synthetic JWT session
// for each isolated Chromium BrowserContext (A, B, C).
import { createServer } from 'vite';
import http from 'node:http';
import { createRequire } from 'node:module';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { extname, resolve } from 'node:path';
import assert from 'node:assert/strict';
export { assertNoticeAckFlow } from './continuousAck.mjs';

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
    const payload = JSON.parse(Buffer.from(parts[1], 'base64url').toString('utf8'));
    return typeof payload.sub === 'string' ? payload.sub : null;
  } catch {
    return null;
  }
}

export function redactText(text, secrets) {
  let out = String(text ?? '');
  for (const s of secrets) {
    if (s && s.length > 8) out = out.split(s).join('[REDACTED]');
  }
  out = out.replace(/Bearer\s+[A-Za-z0-9._-]+/gi, 'Bearer [REDACTED]');
  return out;
}

export function assertNoNestedLeaks(obj, forbiddenTokens, contextLabel) {
  const raw = typeof obj === 'string' ? obj : JSON.stringify(obj);
  for (const token of forbiddenTokens) {
    assert.ok(!raw.includes(token), `[PRIVACY LEAK in ${contextLabel}] Found forbidden token "${token}" in ${raw.slice(0, 600)}`);
  }
}

export async function startContinuousBench(scenarioTag) {
  const ktorPort = process.env.MARKET_KTOR_PORT;
  assert.ok(ktorPort && /^[0-9]+$/.test(ktorPort), 'MARKET_KTOR_PORT required');

  const stdinLines = readFileSync(0, 'utf8').trim().split(/\r?\n/).map((s) => s.trim());
  const [tokenA, tokenB, tokenC, idA, idB, idC] = stdinLines;
  assert.ok(tokenA && tokenB && tokenC && idA && idB && idC, '3 synthetic JWTs and 3 UUIDs required');

  const secrets = [tokenA, tokenB, tokenC];
  const uuidToAccount = new Map([
    [idA, 'A'],
    [idB, 'B'],
    [idC, 'C'],
  ]);

  const outDir = process.env.MARKET_LOT10A_OUT_DIR
    ? resolve(process.env.MARKET_LOT10A_OUT_DIR)
    : resolve('../docs/marche/marche-lot-10a/tmp-10a');
  const visDir = resolve(outDir, 'visuels', scenarioTag);
  mkdirSync(visDir, { recursive: true });

  const assetsRoot = resolve('../backend-root/inazuma-tcg/src/main/resources/images/inz-tcg');

  const httpLog = [];
  const sseLog = [];
  const sqlSnapshots = [];
  const timeline = [];
  const visualsIndex = [];
  const pageErrors = [];
  const consoleErrors = [];
  const failedRequests = [];
  const abortedRequests = [];

  const vitePortCfg = scenarioTag === 'V' ? 5498 : 5499;
  const server = await createServer({
    server: { host: '127.0.0.1', port: vitePortCfg, strictPort: false, ws: false, hmr: false },
    define: {
      'import.meta.env.VITE_API_BASE_URL': JSON.stringify('/ktor/api'),
      'import.meta.env.VITE_BACKEND_URL': JSON.stringify(''),
    },
    plugins: [
      {
        name: 'lot10a-real-ktor-proxy-and-assets',
        configureServer(viteServer) {
          viteServer.middlewares.use((req, res, next) => {
            const urlStr = req.url || '';

            // Serve local static card/booster/team/token images cleanly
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

            // Transparent reverse proxy to real Ktor Netty with passive redacted HTTP/SSE audit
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
              let reqBodyBuf = Buffer.concat(reqChunks);
              let reqBodyText = reqBodyBuf.toString('utf8');

              // Optional strictly opt-in bench-control fault injection (unset on all normal runs!)
              const ackFault = process.env.MARKET_10B_FAULT_ACK || '';
              if (ackFault && req.method === 'POST' && targetPath === '/api/inazuma/market/notices/ack') {
                if (ackFault === `missing:${session}`) {
                  const errBody = JSON.stringify({ error: 'bench_fault_missing_ack' });
                  res.writeHead(503, { 'Content-Type': 'application/json' });
                  res.end(errBody);
                  httpLog.push({
                    ts: startedAt,
                    durationMs: Date.now() - t0,
                    session,
                    method: req.method,
                    path: targetPath,
                    status: 503,
                    cacheControl: null,
                    requestBody: (() => { try { return JSON.parse(reqBodyText); } catch { return reqBodyText; } })(),
                    responseBody: { error: 'bench_fault_missing_ack' },
                    benchFault: ackFault,
                  });
                  return;
                }
                if (ackFault === `wrong_id:${session}`) {
                  reqBodyText = JSON.stringify({ ids: ['999999'] });
                  reqBodyBuf = Buffer.from(reqBodyText, 'utf8');
                }
              }

              const headers = { ...req.headers, host: `127.0.0.1:${ktorPort}` };
              if (ackFault === `wrong_id:${session}` && req.method === 'POST' && targetPath === '/api/inazuma/market/notices/ack') {
                headers['content-length'] = String(reqBodyBuf.length);
              }
              const upstream = http.request(
                {
                  hostname: '127.0.0.1',
                  port: Number(ktorPort),
                  path: targetPath,
                  method: req.method,
                  headers,
                },
                (upRes) => {
                  res.writeHead(upRes.statusCode || 502, upRes.headers);
                  if (typeof res.flushHeaders === 'function') res.flushHeaders();

                  if (isSse) {
                    let sseBuf = '';
                    upRes.on('data', (chunk) => {
                      res.write(chunk);
                      sseBuf += chunk.toString('utf8').replace(/\r\n/g, '\n');
                      let idx;
                      while ((idx = sseBuf.indexOf('\n\n')) !== -1) {
                        const rawFrame = sseBuf.slice(0, idx);
                        sseBuf = sseBuf.slice(idx + 2);
                        let eventName = 'message';
                        const dataLines = [];
                        for (const line of rawFrame.split('\n')) {
                          if (line.startsWith('event:')) eventName = line.slice(6).trim();
                          else if (line.startsWith('data:')) dataLines.push(line.slice(5).trim());
                        }
                        if (dataLines.length) {
                          const dataStr = dataLines.join('\n');
                          let parsed = null;
                          try { parsed = JSON.parse(dataStr); } catch {}
                          sseLog.push({
                            ts: new Date().toISOString(),
                            session,
                            event: eventName,
                            data: parsed ?? redactText(dataStr, secrets),
                          });
                        }
                      }
                    });
                    upRes.on('end', () => res.end());
                    httpLog.push({
                      ts: startedAt,
                      durationMs: Date.now() - t0,
                      session,
                      method: req.method,
                      path: targetPath,
                      status: upRes.statusCode,
                      cacheControl: upRes.headers['cache-control'] || null,
                      sse: true,
                    });
                  } else {
                    const resChunks = [];
                    upRes.on('data', (chunk) => {
                      resChunks.push(chunk);
                      res.write(chunk);
                    });
                    upRes.on('end', () => {
                      res.end();
                      const resText = Buffer.concat(resChunks).toString('utf8');
                      let resJson = null;
                      try { resJson = resText ? JSON.parse(resText) : null; } catch {}
                      let reqJson = null;
                      try { reqJson = reqBodyText ? JSON.parse(reqBodyText) : null; } catch {}
                      const entry = {
                        ts: startedAt,
                        durationMs: Date.now() - t0,
                        session,
                        method: req.method,
                        path: targetPath.replace(idA, '{A}').replace(idB, '{B}').replace(idC, '{C}'),
                        status: upRes.statusCode,
                        cacheControl: upRes.headers['cache-control'] || null,
                        requestBody: reqJson ?? (reqBodyText ? redactText(reqBodyText, secrets) : null),
                        responseBody: resJson ?? (resText ? redactText(resText, secrets) : null),
                      };
                      httpLog.push(entry);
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
        name: 'lot10a-supabase-auth-stub-only',
        enforce: 'pre',
        load(id) {
          // ONLY stub supabase.ts so real authStore.ts, router/index.ts, api.ts, apiStream.ts run unmodified!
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

  async function sqlSnapshot(label) {
    const res = await fetch(`http://127.0.0.1:${ktorPort}/test-control/sql-snapshot?label=${encodeURIComponent(label)}`);
    assert.equal(res.status, 200, `sql-snapshot ${label} failed`);
    const snap = await res.json();
    sqlSnapshots.push(snap);
    return snap;
  }

  async function advanceClock(offsetSeconds, sweep = false) {
    const res = await fetch(`http://127.0.0.1:${ktorPort}/test-control/clock`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ offsetSeconds, sweep }),
    });
    assert.equal(res.status, 200, `clock advance ${offsetSeconds} failed`);
    return res.json();
  }

  function recordStep(step, session, action, expected, observed, extra = {}) {
    timeline.push({
      ts: new Date().toISOString(),
      step,
      session,
      action,
      expected,
      observed,
      ...extra,
    });
  }

  const accountMeta = {
    A: { userId: idA, token: tokenA },
    B: { userId: idB, token: tokenB },
    C: { userId: idC, token: tokenC },
  };

  async function createSession(accountLabel) {
    const meta = accountMeta[accountLabel];
    assert.ok(meta, `Unknown account label ${accountLabel}`);
    const { userId, token } = meta;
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
    page.on('pageerror', (e) => {
      pageErrors.push({ ts: new Date().toISOString(), session: accountLabel, message: redactText(e.message, secrets) });
    });
    page.on('console', (msg) => {
      if (msg.type() === 'error') {
        const txt = msg.text();
        if (txt.includes('[vite]') || txt.includes(`ws://127.0.0.1:${vitePort}`)) return;
        consoleErrors.push({ ts: new Date().toISOString(), session: accountLabel, message: redactText(txt, secrets) });
      }
    });
    page.on('requestfailed', (req) => {
      const u = req.url();
      const err = req.failure()?.errorText || 'unknown';
      const item = {
        ts: new Date().toISOString(),
        session: accountLabel,
        method: req.method(),
        url: redactText(u, secrets),
        error: err,
      };
      // Intentional AbortController cancellation on superseded GET reads or SSE teardown
      if (req.method() === 'GET' && err.includes('ERR_ABORTED')) {
        abortedRequests.push(item);
        return;
      }
      failedRequests.push(item);
    });

    // Navigate to real /inazuma/home via real Vue Router!
    await page.goto(`${origin}/inazuma/home`, { waitUntil: 'domcontentloaded' });
    await page.locator('[data-testid="home-market-button"]').waitFor({ state: 'visible' });
    // Wait briefly for SSE 'connected' frame for this session
    const deadline = Date.now() + 8000;
    while (Date.now() < deadline) {
      if (sseLog.some((e) => e.session === accountLabel && e.event === 'connected')) break;
      await page.waitForTimeout(50);
    }
    assert.ok(
      sseLog.some((e) => e.session === accountLabel && e.event === 'connected'),
      `Session ${accountLabel} did not establish real SSE connection on /inazuma/home`,
    );
    return { ctx, page, label: accountLabel, userId };
  }

  async function measureHomeMarketTarget(page) {
    return page.evaluate(() => {
      const btn = document.querySelector('[data-testid="home-market-button"]');
      const title = btn?.querySelector('.bottom-title');
      const diode = btn?.querySelector('[data-testid="home-market-diode"]');
      if (!btn || !title) return null;
      const br = btn.getBoundingClientRect();
      const tr = title.getBoundingClientRect();
      const dr = diode ? diode.getBoundingClientRect() : null;
      const style = getComputedStyle(btn);
      const borderL = parseFloat(style.borderLeftWidth) || 0;
      const borderR = parseFloat(style.borderRightWidth) || 0;
      const padL = parseFloat(style.paddingLeft) || 0;
      const padR = parseFloat(style.paddingRight) || 0;
      return {
        viewport: { width: window.innerWidth, height: window.innerHeight },
        docScrollWidth: document.documentElement.scrollWidth,
        docOverflowPx: Math.round(document.documentElement.scrollWidth - window.innerWidth),
        button: {
          x: Math.round(br.x),
          y: Math.round(br.y),
          width: Math.round(br.width),
          height: Math.round(br.height),
          aspectRatio: Number((br.height / Math.max(1, br.width)).toFixed(2)),
          borderL,
          borderR,
          padL,
          padR,
        },
        title: {
          text: title.textContent?.trim() || '',
          width: Math.round(tr.width),
          height: Math.round(tr.height),
          leftClearanceFromBorderPx: Math.round(tr.left - (br.left + borderL)),
          rightClearanceFromBorderPx: Math.round((br.right - borderR) - tr.right),
          clipsOrTouchesBorder:
            tr.left < br.left + borderL + 4 || tr.right > br.right - borderR - 4,
        },
        diode: dr
          ? {
              x: Math.round(dr.x),
              y: Math.round(dr.y),
              width: Math.round(dr.width),
              height: Math.round(dr.height),
              offsetFromRightPx: Math.round(br.right - dr.right),
              insideRightHalf: dr.left >= br.left + br.width / 2,
            }
          : null,
      };
    });
  }

  async function captureView(page, fileBase, meta, viewport = { width: 1440, height: 900 }) {
    const prev = page.viewportSize() || { width: 1440, height: 900 };
    if (prev.width !== viewport.width || prev.height !== viewport.height) {
      await page.setViewportSize(viewport);
      await page.waitForTimeout(150);
    }
    const overflow = await page.evaluate(() => {
      const doc = document.documentElement;
      const modal = document.querySelector('[data-testid="market-detail-modal"]');
      const dlg = document.querySelector('dialog[open]');
      return {
        docOverflow: Math.round(doc.scrollWidth - window.innerWidth),
        modalOverflow: modal ? Math.round(modal.scrollWidth - modal.clientWidth) : 0,
        dialogOverflow: dlg ? Math.round(dlg.scrollWidth - dlg.clientWidth) : 0,
      };
    });
    const file = `${fileBase}-${viewport.width}x${viewport.height}.png`;
    await page.screenshot({ path: resolve(visDir, file) });
    visualsIndex.push({
      file: `${scenarioTag}/${file}`,
      scenario: scenarioTag,
      viewport: `${viewport.width}x${viewport.height}`,
      overflow,
      ...meta,
    });
    if (prev.width !== viewport.width || prev.height !== viewport.height) {
      await page.setViewportSize(prev);
      await page.waitForTimeout(80);
    }
    return overflow;
  }

  async function saveArtifacts(summary) {
    const auditDir = resolve(outDir, 'audit');
    mkdirSync(auditDir, { recursive: true });
    writeFileSync(resolve(auditDir, `audit-${scenarioTag}.json`), JSON.stringify({
      scenario: scenarioTag,
      pass: process.env.MARKET_10A_PASS || 'run',
      nodeVersion: process.version,
      nodeExecPath: process.execPath,
      vitePort,
      ktorPort: Number(ktorPort),
      summary,
      timeline,
      pageErrors,
      consoleErrors,
      failedRequests,
      abortedRequests,
      visualsCount: visualsIndex.length,
    }, null, 2));
    writeFileSync(resolve(auditDir, `http-${scenarioTag}.json`), JSON.stringify({
      scenario: scenarioTag,
      httpCalls: httpLog,
      sseFrames: sseLog,
    }, null, 2));
    writeFileSync(resolve(auditDir, `sql-${scenarioTag}.json`), JSON.stringify({
      scenario: scenarioTag,
      snapshots: sqlSnapshots,
    }, null, 2));
    writeFileSync(resolve(auditDir, `visuals-${scenarioTag}.json`), JSON.stringify(visualsIndex, null, 2));
  }

  async function closeAll(sessions) {
    for (const s of sessions) {
      await s.ctx.close().catch(() => {});
    }
    await browser.close().catch(() => {});
    await server.close().catch(() => {});
  }

  return {
    ktorPort,
    origin,
    idA,
    idB,
    idC,
    httpLog,
    sseLog,
    sqlSnapshots,
    timeline,
    visualsIndex,
    pageErrors,
    consoleErrors,
    failedRequests,
    sqlSnapshot,
    advanceClock,
    recordStep,
    createSession,
    measureHomeMarketTarget,
    captureView,
    saveArtifacts,
    closeAll,
  };
}
