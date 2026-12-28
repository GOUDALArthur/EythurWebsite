// Lot 10C · C3 (Lisibilité aperçus/détails + priorité TechniqueLearntDisplay) & C4 (Souris, clavier, tactile, accueil)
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
const visDir = resolve(outDir, 'visuels', 'C3C4');
const auditDir = resolve(outDir, 'audit');
mkdirSync(visDir, { recursive: true });
mkdirSync(auditDir, { recursive: true });

const assetsRoot = resolve('../backend-root/inazuma-tcg/src/main/resources/images/inz-tcg');

const httpLog = [];
const sseLog = [];
const visualsIndex = [];
const pageErrors = [];
const consoleErrors = [];
const uuidToAccount = new Map([[idA, 'A'], [idB, 'B'], [idC, 'C']]);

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
  server: { host: '127.0.0.1', port: 5495, strictPort: false, ws: false, hmr: false },
  define: {
    'import.meta.env.VITE_API_BASE_URL': JSON.stringify('/ktor/api'),
    'import.meta.env.VITE_BACKEND_URL': JSON.stringify(''),
  },
  plugins: [
    {
      name: 'lot10c-c3c4-proxy',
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
                    httpLog.push({
                      ts: startedAt,
                      durationMs: Date.now() - t0,
                      session,
                      method: req.method,
                      path: targetPath.replace(idA, '{A}').replace(idB, '{B}').replace(idC, '{C}'),
                      status: upRes.statusCode,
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
  return { ctx, page, label };
}

async function capture(page, name, meta, viewport = null) {
  const prev = page.viewportSize() || { width: 1440, height: 900 };
  const target = viewport || prev;
  if (prev.width !== target.width || prev.height !== target.height) {
    await page.setViewportSize(target);
    await page.waitForTimeout(160);
  }
  const file = `${name}-${target.width}x${target.height}.png`;
  await page.screenshot({ path: resolve(visDir, file) });
  visualsIndex.push({ file: `C3C4/${file}`, viewport: `${target.width}x${target.height}`, ...meta });
  if (prev.width !== target.width || prev.height !== target.height) {
    await page.setViewportSize(prev);
    await page.waitForTimeout(80);
  }
  return file;
}

/**
 * Inspects TechniqueLearntDisplay bars & effective tooltip clipping against EVERY ancestor with overflow clipping.
 * Checks expected bar count and segment counts BEFORE any .every()!
 */
async function inspectTechniqueProgressions(page, containerSelector, capturePrefix, metaBase, viewport) {
  const prev = page.viewportSize() || { width: 1440, height: 900 };
  if (prev.width !== viewport.width || prev.height !== viewport.height) {
    await page.setViewportSize(viewport);
    await page.waitForTimeout(160);
  }

  const summary = await page.evaluate((sel) => {
    const root = document.querySelector(sel);
    if (!root) return { foundRoot: false };
    const displays = Array.from(root.querySelectorAll('.technique-mastery-display'));
    return {
      foundRoot: true,
      displayCount: displays.length,
      bars: displays.map((d, idx) => {
        const levelText = d.querySelector('.level-text')?.textContent?.trim() || '';
        const rects = Array.from(d.querySelectorAll('.progress-rect'));
        const filled = rects.filter((r) => r.classList.contains('filled')).length;
        const scrollWrap = d.parentElement;
        const wrapStyle = scrollWrap ? getComputedStyle(scrollWrap) : null;
        return {
          idx,
          levelText,
          segmentCount: rects.length,
          filledCount: filled,
          wrapOverflowX: wrapStyle?.overflowX || null,
          wrapOverflowY: wrapStyle?.overflowY || null,
          wrapScrollWidth: scrollWrap ? Math.round(scrollWrap.scrollWidth) : 0,
          wrapClientWidth: scrollWrap ? Math.round(scrollWrap.clientWidth) : 0,
          canScrollHorizontally: scrollWrap ? scrollWrap.scrollWidth > scrollWrap.clientWidth + 2 : false,
        };
      }),
    };
  }, containerSelector);

  assert.equal(summary.foundRoot, true, `Container ${containerSelector} not found`);
  assert.equal(summary.displayCount, 2, `Expected exactly 2 TechniqueLearntDisplay components in ${containerSelector}, got ${summary.displayCount}`);
  const shortBar = summary.bars.find((b) => b.segmentCount === 4);
  const longBar = summary.bars.find((b) => b.segmentCount === 100);
  assert.ok(shortBar, `Expected short bar with 4 segments: ${JSON.stringify(summary.bars)}`);
  assert.ok(longBar, `Expected long bar with 100 segments: ${JSON.stringify(summary.bars)}`);
  assert.equal(shortBar.levelText, '1');
  assert.equal(shortBar.filledCount, 2);
  assert.equal(longBar.levelText, '2');
  assert.equal(longBar.filledCount, 64);
  assert.equal(longBar.canScrollHorizontally, true, `Long bar (100 segments) must overflow horizontally inside bounded scroll container: ${JSON.stringify(longBar)}`);

  // Verify both ends of the long bar (segment 1 at scrollLeft=0, segment 100 after scrolling to max)
  const endsCheck = await page.evaluate(({ sel, longIdx }) => {
    const root = document.querySelector(sel);
    const d = root.querySelectorAll('.technique-mastery-display')[longIdx];
    const wrap = d.parentElement;
    const rects = d.querySelectorAll('.progress-rect');
    const first = rects[0];
    const last = rects[rects.length - 1];
    wrap.scrollLeft = 0;
    const wr0 = wrap.getBoundingClientRect();
    const fr0 = first.getBoundingClientRect();
    const firstVisibleAtStart = fr0.left >= wr0.left - 1 && fr0.right <= wr0.right + 1;

    wrap.scrollLeft = wrap.scrollWidth;
    const wrEnd = wrap.getBoundingClientRect();
    const lrEnd = last.getBoundingClientRect();
    const lastVisibleAtEnd = lrEnd.left >= wrEnd.left - 1 && lrEnd.right <= wrEnd.right + 1;
    const scrolledLeft = Math.round(wrap.scrollLeft);
    wrap.scrollLeft = 0;
    return { firstVisibleAtStart, lastVisibleAtEnd, scrolledLeft };
  }, { sel: containerSelector, longIdx: longBar.idx });
  assert.equal(endsCheck.firstVisibleAtStart, true, `First segment not visible at start: ${JSON.stringify(endsCheck)}`);
  assert.equal(endsCheck.lastVisibleAtEnd, true, `Last segment (#100) not visible after horizontal scroll: ${JSON.stringify(endsCheck)}`);
  assert.ok(endsCheck.scrolledLeft > 50, `Expected meaningful horizontal scroll, got ${endsCheck.scrolledLeft}`);

  // Hover each bar (short AND long) and measure EFFECTIVE tooltip visibility considering ALL clipping ancestors!
  const tooltipChecks = [];
  for (const bar of [shortBar, longBar]) {
    const loc = page.locator(`${containerSelector} .technique-mastery-display`).nth(bar.idx);
    await loc.scrollIntoViewIfNeeded();
    const box = await loc.boundingBox();
    assert.ok(box, `No bounding box for TechniqueLearntDisplay #${bar.idx}`);
    // Hover over visible portion of the bar (near left end so it's inside the scroll container!)
    await page.mouse.move(box.x + Math.min(24, box.width / 2), box.y + box.height / 2);
    await page.waitForTimeout(260);

    const tipMeasure = await page.evaluate(({ sel, idx }) => {
      const root = document.querySelector(sel);
      const disp = root.querySelectorAll('.technique-mastery-display')[idx];
      // Support both in-place .custom-tooltip and teleported [data-technique-tooltip="true"]
      const tip = disp.querySelector('.custom-tooltip') || document.querySelector('[data-technique-tooltip="true"]');
      if (!tip) return { exists: false };
      const st = getComputedStyle(tip);
      const r = tip.getBoundingClientRect();
      // Compute intersection with viewport AND every ancestor that clips overflow!
      let visLeft = Math.max(0, r.left);
      let visTop = Math.max(0, r.top);
      let visRight = Math.min(window.innerWidth, r.right);
      let visBottom = Math.min(window.innerHeight, r.bottom);
      const clippingAncestors = [];
      let cur = tip.parentElement;
      while (cur && cur !== document.documentElement) {
        const cs = getComputedStyle(cur);
        const clipsX = cs.overflowX !== 'visible';
        const clipsY = cs.overflowY !== 'visible';
        if (clipsX || clipsY) {
          const cr = cur.getBoundingClientRect();
          const beforeH = Math.max(0, visBottom - visTop);
          const beforeW = Math.max(0, visRight - visLeft);
          if (clipsX) {
            visLeft = Math.max(visLeft, cr.left);
            visRight = Math.min(visRight, cr.right);
          }
          if (clipsY) {
            visTop = Math.max(visTop, cr.top);
            visBottom = Math.min(visBottom, cr.bottom);
          }
          const afterH = Math.max(0, visBottom - visTop);
          const afterW = Math.max(0, visRight - visLeft);
          if (afterH < beforeH - 0.5 || afterW < beforeW - 0.5) {
            clippingAncestors.push({
              tag: cur.tagName,
              className: cur.className?.toString?.().slice(0, 80) || '',
              overflowX: cs.overflowX,
              overflowY: cs.overflowY,
              rect: { top: Math.round(cr.top), bottom: Math.round(cr.bottom), left: Math.round(cr.left), right: Math.round(cr.right) },
              clippedHeightFromTo: [Math.round(beforeH), Math.round(afterH)],
            });
          }
        }
        cur = cur.parentElement;
      }
      const visW = Math.max(0, visRight - visLeft);
      const visH = Math.max(0, visBottom - visTop);
      return {
        exists: true,
        text: tip.textContent?.trim() || '',
        teleported: !disp.contains(tip),
        opacity: parseFloat(st.opacity),
        visibility: st.visibility,
        rect: { left: Math.round(r.left), top: Math.round(r.top), width: Math.round(r.width), height: Math.round(r.height) },
        visibleWidth: Math.round(visW),
        visibleHeight: Math.round(visH),
        visibleRatio: r.width > 0 && r.height > 0 ? Number(((visW * visH) / (r.width * r.height)).toFixed(3)) : 0,
        clippingAncestors,
      };
    }, { sel: containerSelector, idx: bar.idx });

    if (bar === longBar) {
      await capture(page, `${capturePrefix}-long-tooltip`, {
        ...metaBase,
        step: `Infobulle TechniqueLearntDisplay longue (100 segments) au survol`,
      }, viewport);
    }

    tooltipChecks.push({ barKind: bar === shortBar ? 'short' : 'long', ...tipMeasure });
    // Move mouse away to dismiss
    await page.mouse.move(4, 4);
    await page.waitForTimeout(100);
  }

  if (prev.width !== viewport.width || prev.height !== viewport.height) {
    await page.setViewportSize(prev);
    await page.waitForTimeout(80);
  }

  return { summary, endsCheck, tooltipChecks };
}

const report = {
  pass: process.env.MARKET_10A_PASS || 'run',
  c3: {},
  c4: {},
  failures: [],
};

const strictMode = process.env.MARKET_10C_COLLECT_ALL !== '1';
function check(name, cond, detail) {
  if (!cond) {
    report.failures.push({ name, detail });
    if (strictMode) {
      assert.fail(`[${name}] ${detail}`);
    }
  }
}

const deskA = await createContext('A-desk', idA, tokenA, { viewport: { width: 1440, height: 900 }, hasTouch: false });
const deskB = await createContext('B-desk', idB, tokenB, { viewport: { width: 1440, height: 900 }, hasTouch: false });
const pageA = deskA.page;
const pageB = deskB.page;

try {
  // =========================================================================
  // C4.4 · HOME PAGE AT 1440x900 AND 375x812 (BUTTON, DIODE, FOCUS, MAINHEADER +331px ISOLATION)
  // =========================================================================
  await pageA.goto(`${origin}/inazuma/home`, { waitUntil: 'domcontentloaded' });
  await pageA.locator('[data-testid="home-market-button"]').waitFor({ state: 'visible' });
  await pageA.waitForTimeout(300);

  const measureHome = async (page, vp) => {
    await page.setViewportSize(vp);
    await page.waitForTimeout(160);
    return page.evaluate(() => {
      const vw = window.innerWidth;
      const docScroll = document.documentElement.scrollWidth;
      const header = document.querySelector('header');
      const headerParts = header ? Array.from(header.children).map((el) => {
        const r = el.getBoundingClientRect();
        return {
          tag: el.tagName,
          id: el.id || null,
          className: el.className || null,
          text: el.textContent?.trim().slice(0, 60) || '',
          left: Math.round(r.left),
          right: Math.round(r.right),
          width: Math.round(r.width),
          height: Math.round(r.height),
          overflowRightPx: Math.round(r.right - vw),
        };
      }) : [];
      const navLinks = Array.from(document.querySelectorAll('header nav a, header .auth-links button')).map((el) => {
        const r = el.getBoundingClientRect();
        return {
          tag: el.tagName,
          text: el.textContent?.trim() || '',
          left: Math.round(r.left),
          right: Math.round(r.right),
          width: Math.round(r.width),
          overflowRightPx: Math.round(r.right - vw),
        };
      });
      const topDiv = document.querySelector('#top-div');
      const botDiv = document.querySelector('#bot-div');
      const btn = document.querySelector('[data-testid="home-market-button"]');
      const diode = document.querySelector('[data-testid="home-market-diode"]');
      const title = btn?.querySelector('.bottom-title');
      const br = btn?.getBoundingClientRect();
      const tr = title?.getBoundingClientRect();
      const dr = diode?.getBoundingClientRect();
      return {
        viewport: { width: vw, height: window.innerHeight },
        docScrollWidth: docScroll,
        docOverflowPx: Math.round(docScroll - vw),
        headerRect: header ? { width: Math.round(header.getBoundingClientRect().width), scrollWidth: header.scrollWidth, right: Math.round(header.getBoundingClientRect().right) } : null,
        headerParts,
        navLinks,
        topDivRight: topDiv ? Math.round(topDiv.getBoundingClientRect().right) : null,
        topDivScrollWidth: topDiv ? topDiv.scrollWidth : null,
        botDivRight: botDiv ? Math.round(botDiv.getBoundingClientRect().right) : null,
        botDivScrollWidth: botDiv ? botDiv.scrollWidth : null,
        homeContentExceedsViewport: Boolean(
          (topDiv && topDiv.getBoundingClientRect().right > vw + 1) ||
          (botDiv && botDiv.getBoundingClientRect().right > vw + 1),
        ),
        marketButton: br ? {
          x: Math.round(br.x), y: Math.round(br.y), width: Math.round(br.width), height: Math.round(br.height),
          titleLeftClearance: tr ? Math.round(tr.left - br.left) : null,
          titleRightClearance: tr ? Math.round(br.right - tr.right) : null,
        } : null,
        diode: dr && br ? {
          x: Math.round(dr.x), y: Math.round(dr.y), width: Math.round(dr.width), height: Math.round(dr.height),
          insideButton: dr.left >= br.left && dr.right <= br.right && dr.top >= br.top && dr.bottom <= br.bottom,
        } : null,
      };
    });
  };

  report.c4.homeDesktop = await measureHome(pageA, { width: 1440, height: 900 });
  await capture(pageA, 'C4-01-home-desktop', { bloc: 'C4', step: 'Accueil bureau bouton Marché + diode', role: 'A', mode: 'clavier/souris' });
  report.c4.homeMobile = await measureHome(pageA, { width: 375, height: 812 });
  await capture(pageA, 'C4-02-home-mobile-375', { bloc: 'C4', step: 'Accueil 375px bouton Marché + diode + diagnostic MainHeader', role: 'A', mode: '375px' });
  await pageA.setViewportSize({ width: 1440, height: 900 });
  await pageA.waitForTimeout(120);

  assert.equal(report.c4.homeMobile.homeContentExceedsViewport, false, 'Home.vue content (#top-div/#bot-div) must NOT overflow 375px');
  assert.ok(report.c4.homeMobile.marketButton.width >= 300, `Home Market button at 375px should be wide: ${JSON.stringify(report.c4.homeMobile.marketButton)}`);
  assert.equal(report.c4.homeMobile.diode?.insideButton, true, 'Home Market diode must sit inside button at 375px');

  // =========================================================================
  // C4.1 · REAL KEYBOARD ENTRY FROM HOME VIA TAB + ENTER (ZERO .focus()!)
  // =========================================================================
  await pageA.goto(`${origin}/inazuma/home`, { waitUntil: 'domcontentloaded' });
  await pageA.locator('[data-testid="home-market-button"]').waitFor({ state: 'visible' });
  const tabSequenceHome = [];
  let reachedHomeMarket = false;
  for (let i = 0; i < 20; i++) {
    await pageA.keyboard.press('Tab');
    const active = await pageA.evaluate(() => {
      const el = document.activeElement;
      if (!el) return null;
      const cs = getComputedStyle(el);
      return {
        tag: el.tagName,
        testid: el.getAttribute('data-testid'),
        text: el.textContent?.trim().slice(0, 40),
        focusVisible: el.matches(':focus-visible'),
        outlineStyle: cs.outlineStyle,
        outlineWidth: cs.outlineWidth,
      };
    });
    tabSequenceHome.push(active);
    if (active?.testid === 'home-market-button') {
      reachedHomeMarket = true;
      break;
    }
  }
  assert.equal(reachedHomeMarket, true, `Failed to reach home-market-button via real Tab: ${JSON.stringify(tabSequenceHome)}`);
  const lastHomeTab = tabSequenceHome[tabSequenceHome.length - 1];
  assert.equal(lastHomeTab.focusVisible, true, 'home-market-button must match :focus-visible on real Tab');
  assert.notEqual(lastHomeTab.outlineStyle, 'none', `home-market-button must have visible focus outline: ${JSON.stringify(lastHomeTab)}`);
  await capture(pageA, 'C4-03-home-keyboard-focus', { bloc: 'C4', step: 'Focus clavier visible par Tab sur bouton Marché', role: 'A', mode: 'clavier' });

  await pageA.keyboard.press('Enter');
  await pageA.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });
  assert.ok(pageA.url().includes('/inazuma/market'), `Enter on home-market-button must navigate to /inazuma/market, got ${pageA.url()}`);

  // Recap dialog is guaranteed to open on Market entry (seeded offline notice for A): wait explicitly so it never pops up mid-Tab!
  await pageA.locator('[data-testid="market-recap-dialog"]').waitFor({ state: 'visible', timeout: 8000 });
  await capture(pageA, 'C4-09-recap-dialog-desktop', { bloc: 'C4', step: 'Récapitulatif des avis hors ligne à l’entrée du Marché', role: 'A', mode: 'clavier' });
  await capture(pageA, 'C4-09-recap-dialog-mobile', { bloc: 'C4', step: 'Récapitulatif des avis hors ligne à 375px', role: 'A', mode: '375px' }, { width: 375, height: 812 });
  report.c4.recapDialogSeen = true;
  await pageA.locator('[data-testid="confirm-dialog-confirm"]').click();
  await pageA.locator('[data-testid="market-recap-dialog"]').waitFor({ state: 'detached' });

  // Test keyboard selection in MarketFilterBar catalog search (#market-model-search)
  let reachedSearch = false;
  for (let i = 0; i < 20; i++) {
    await pageA.keyboard.press('Tab');
    const id = await pageA.evaluate(() => document.activeElement?.id || '');
    if (id === 'market-model-search') {
      reachedSearch = true;
      break;
    }
  }
  assert.equal(reachedSearch, true, 'Must reach #market-model-search via real Tab');
  await pageA.keyboard.type('Modele Sans Resultat');
  await pageA.waitForTimeout(150);
  await pageA.keyboard.press('Tab');
  await pageA.waitForTimeout(240); // Wait past blur timeout (180ms) to detect if listbox vanished on Tab!
  const listboxOptionFocused = await pageA.evaluate(() => Boolean(document.activeElement?.closest('[role="listbox"]')));
  if (listboxOptionFocused) {
    await pageA.keyboard.press('Enter');
    await pageA.waitForTimeout(200);
  }
  const chipSelectedViaKeyboard = await pageA.locator('[data-testid="selected-model-chip"]').isVisible().catch(() => false);
  report.c4.keyboardCatalogSearch = { listboxOptionFocused, chipSelectedViaKeyboard };
  check(
    'C4_KEYBOARD_CATALOG_SELECT',
    listboxOptionFocused && chipSelectedViaKeyboard,
    `Keyboard Tab+Enter on catalog search listbox failed: listboxOptionFocused=${listboxOptionFocused}, chipSelectedViaKeyboard=${chipSelectedViaKeyboard}`,
  );
  if (chipSelectedViaKeyboard) {
    await pageA.locator('[data-testid="reset-filters"]').click();
    await pageA.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });
  } else {
    await pageA.locator('#market-model-search').fill('');
    await pageA.keyboard.press('Escape');
  }

  // =========================================================================
  // C3.1 · MIXED PREVIEWS TOGETHER (BLUE AUCTION, PURPLE TRADE 1/3/16, YELLOW MINE + DIODE, GRAY INELIGIBLE)
  // =========================================================================
  await pageA.waitForTimeout(200);
  const previewAudit = await pageA.evaluate(() => {
    const cards = Array.from(document.querySelectorAll('[data-testid="market-grid"] [data-ad-id]'));
    return cards.map((el) => {
      const id = el.getAttribute('data-ad-id');
      const cs = getComputedStyle(el);
      const diode = el.querySelector('.market-diode');
      const hidden = el.querySelector('[data-testid="hidden-count"]')?.textContent?.trim() || null;
      const visibleText = Array.from(el.querySelectorAll('*'))
        .filter((n) => !n.classList.contains('sr-only') && !n.closest('.sr-only'))
        .map((n) => Array.from(n.childNodes).filter((c) => c.nodeType === 3).map((c) => c.textContent).join(''))
        .join(' ')
        .replace(/\s+/g, ' ')
        .trim();
      return {
        id,
        classes: el.className,
        boxShadow: cs.boxShadow,
        hasDiode: Boolean(diode),
        diodeClasses: diode?.className || null,
        hiddenCountText: hidden,
        fanItemCount: el.querySelectorAll('.fan-item').length || (el.querySelector('.single-card-wrap') ? 1 : 0),
        visibleText,
      };
    });
  });
  report.c3.previewAudit = previewAudit;
  // Ad 1 = Blue auction, Ad 2 = Gray ineligible, Ad 3 = Purple trade (3 cards), Ad 4 = Purple trade (16 cards -> +13), Ad 5 = Yellow personal + diode, Ad 6 = Purple trade (1 card)
  assert.ok(previewAudit.find((p) => p.id === '1')?.classes.includes('market-ad--auction'));
  assert.ok(previewAudit.find((p) => p.id === '2')?.classes.includes('market-ad--ineligible'));
  assert.ok(previewAudit.find((p) => p.id === '3')?.classes.includes('market-ad--trade'));
  assert.equal(previewAudit.find((p) => p.id === '4')?.hiddenCountText, '+13');
  assert.ok(previewAudit.find((p) => p.id === '5')?.classes.includes('market-ad--mine'));
  assert.equal(previewAudit.find((p) => p.id === '5')?.hasDiode, true, 'Yellow personal Ad 5 must show contrast-bordered diode');
  // Excluded info check: no seller pseudonyms, no "Enchère"/"Échange", no "réserve" in visible preview text
  for (const p of previewAudit) {
    assert.ok(!/Alpha|Beta|Gamma|Anonyme|réserve|offre|enchère|échange/i.test(p.visibleText), `Forbidden preview text on Ad ${p.id}: "${p.visibleText}"`);
  }

  // Click isolation: favorite toggle and wishes icon must NOT open detail!
  await pageA.locator('[data-ad-id="1"] [data-testid="favorite-toggle"]').click();
  await pageA.waitForTimeout(200);
  assert.equal(await pageA.locator('[data-testid="market-detail-modal"]').count(), 0, 'Clicking favorite star must NOT open detail');
  await pageA.locator('[data-ad-id="4"] button[aria-label*="souhaits"]').click();
  await pageA.waitForTimeout(150);
  assert.equal(await pageA.locator('[data-testid="market-detail-modal"]').count(), 0, 'Clicking wishes icon must NOT open detail');
  assert.equal(await pageA.locator('[data-ad-id="4"] .wishes-popover').isVisible(), true, 'Wishes popover must be visible');
  await capture(pageA, 'C3-01-mixed-grid-and-wishes-desktop', { bloc: 'C3', step: 'Grille mixte (enchère bleue, échange violet 1/3/16 +13, perso jaune + diode, inéligible grise) + souhaits', role: 'A', mode: 'souris' });
  await capture(pageA, 'C3-01-mixed-grid-mobile', { bloc: 'C3', step: 'Grille mixte à 375px', role: 'A', mode: '375px' }, { width: 375, height: 812 });
  await pageA.keyboard.press('Escape');

  // Consult ineligible grayed Ad 2 (must open detail cleanly!)
  await pageA.locator('[data-ad-id="2"]').click();
  await pageA.locator('[data-testid="auction-detail-content"]').waitFor({ state: 'visible' });
  assert.equal(await pageA.locator('[data-testid="bid-submit-btn"]').isDisabled(), true, 'Ineligible ad must disable bidding');
  await pageA.locator('[data-testid="close-detail"]').click();
  await pageA.locator('[data-testid="market-detail-modal"]').waitFor({ state: 'detached' });

  // =========================================================================
  // C4.1 (cont.) + C3.2 + C3.3 + C4.2 · KEYBOARD OPEN AD 1 -> AUCTION DETAIL + TECHNIQUE TOOLTIPS + PERSONAL COPIES 250ms/300ms
  // =========================================================================
  // Tab to Ad 1 card and press Enter (NO .focus()!)
  await pageA.locator('[data-testid="market-sort"]').focus(); // wait: let's Tab cleanly from sort -> card 1 without focusing card 1 directly!
  let reachedAd1ByTab = false;
  for (let i = 0; i < 15; i++) {
    await pageA.keyboard.press('Tab');
    const aid = await pageA.evaluate(() => document.activeElement?.getAttribute?.('data-ad-id') || '');
    if (aid === '1') {
      reachedAd1ByTab = true;
      break;
    }
  }
  assert.equal(reachedAd1ByTab, true, 'Must reach Ad 1 via real Tab');
  await pageA.keyboard.press('Enter');
  await pageA.locator('[data-testid="auction-detail-content"]').waitFor({ state: 'visible' });

  // Verify blurred backdrop, leading yellow price, bid bubbles, custom amount preserved on outbid!
  const auctionBackdropBlur = await pageA.evaluate(() => getComputedStyle(document.querySelector('[data-testid="market-detail-modal"]')).backdropFilter);
  assert.ok(auctionBackdropBlur.includes('blur'), `Expected blurred backdrop, got ${auctionBackdropBlur}`);

  // C3.3 PRIORITY: Inspect TechniqueLearntDisplay (short 4 + long 100) on Auction Detail at 1440x900 AND 375x812!
  const aucTechDesk = await inspectTechniqueProgressions(
    pageA,
    '[data-testid="auction-techniques-panel"]',
    'C3-02-auction-tech-desktop',
    { bloc: 'C3', role: 'A', mode: 'souris' },
    { width: 1440, height: 900 },
  );
  const aucTechMob = await inspectTechniqueProgressions(
    pageA,
    '[data-testid="auction-techniques-panel"]',
    'C3-03-auction-tech-mobile',
    { bloc: 'C3', role: 'A', mode: '375px' },
    { width: 375, height: 812 },
  );
  report.c3.auctionTechDesktop = aucTechDesk;
  report.c3.auctionTechMobile = aucTechMob;

  for (const tip of [...aucTechDesk.tooltipChecks, ...aucTechMob.tooltipChecks]) {
    check(
      `C3_AUCTION_TECH_TOOLTIP_${tip.barKind}`,
      tip.exists && tip.opacity >= 0.9 && tip.visibleRatio >= 0.95,
      `Auction TechniqueLearntDisplay tooltip clipped or hidden: ${JSON.stringify(tip)}`,
    );
  }

  // C4.2 Mouse hover timing on UserCardList (MarketPersonalCopiesTooltip):
  // 1) Leave trigger without joining popover -> closes after 300ms
  const triggerLoc = pageA.locator('[data-testid="personal-copies-trigger"]');
  const trigBox = await triggerLoc.boundingBox();
  await pageA.mouse.move(trigBox.x + trigBox.width / 2, trigBox.y + trigBox.height / 2);
  await pageA.locator('[data-testid="personal-copies-popover"]').waitFor({ state: 'visible' });
  await pageA.mouse.move(10, 10);
  await pageA.waitForTimeout(420);
  const closedWithoutJoin = !(await pageA.locator('[data-testid="personal-copies-popover"]').isVisible());
  assert.equal(closedWithoutJoin, true, 'UserCardList popover must close >300ms after leaving trigger without joining');

  // 2) Hover trigger -> leave -> wait 250ms -> enter popover -> stay >300ms (380ms) -> still open -> leave -> closes!
  await pageA.mouse.move(trigBox.x + trigBox.width / 2, trigBox.y + trigBox.height / 2);
  await pageA.locator('[data-testid="personal-copies-popover"]').waitFor({ state: 'visible' });
  const popBox = await pageA.locator('[data-testid="personal-copies-popover"]').boundingBox();
  await pageA.mouse.move(10, 10); // leave trigger
  await pageA.waitForTimeout(250);
  assert.equal(await pageA.locator('[data-testid="personal-copies-popover"]').isVisible(), true, 'Popover must still be open at 250ms');
  await pageA.mouse.move(popBox.x + popBox.width / 2, popBox.y + Math.min(40, popBox.height / 2)); // join UserCardList!
  await pageA.waitForTimeout(380); // stay > 300ms
  const stayedOpenInList = await pageA.locator('[data-testid="personal-copies-popover"]').isVisible();
  assert.equal(stayedOpenInList, true, 'UserCardList popover must remain open after joining at 250ms and staying >300ms');
  await capture(pageA, 'C4-04-personal-copies-hover-open', { bloc: 'C4', step: 'UserCardList rejoint à 250ms et maintenu >300ms', role: 'A', mode: 'souris' });
  await pageA.mouse.move(10, 10); // leave popover
  await pageA.waitForTimeout(420);
  assert.equal(await pageA.locator('[data-testid="personal-copies-popover"]').isVisible(), false, 'UserCardList must close after leaving popover');

  // Keyboard focus & Escape return on MarketPersonalCopiesTooltip
  await pageA.locator('[data-testid="close-detail"]').focus();
  let reachedPersonalTrigger = false;
  for (let i = 0; i < 10; i++) {
    await pageA.keyboard.press('Tab');
    if ((await pageA.evaluate(() => document.activeElement?.getAttribute('data-testid'))) === 'personal-copies-trigger') {
      reachedPersonalTrigger = true;
      break;
    }
  }
  assert.equal(reachedPersonalTrigger, true, 'Must reach personal-copies-trigger via Tab');
  await pageA.locator('[data-testid="personal-copies-popover"]').waitFor({ state: 'visible' });
  await pageA.keyboard.press('Tab'); // enters personal-copies-popover (tabindex="0")
  await pageA.waitForTimeout(100);
  assert.equal(await pageA.locator('[data-testid="personal-copies-popover"]').isVisible(), true, 'Popover must stay open while focused');
  await pageA.keyboard.press('Escape');
  await pageA.waitForTimeout(100);
  const afterPersonalEsc = await pageA.evaluate(() => ({
    popoverVisible: Boolean(document.querySelector('[data-testid="personal-copies-popover"]')),
    modalStillOpen: Boolean(document.querySelector('[data-testid="market-detail-modal"]')),
    activeTestId: document.activeElement?.getAttribute?.('data-testid') || document.activeElement?.tagName,
  }));
  report.c4.personalCopiesTimingAndKeyboard = { closedWithoutJoin, stayedOpenInList, afterPersonalEsc };
  check(
    'C4_PERSONAL_COPIES_ESC_FOCUS',
    !afterPersonalEsc.popoverVisible && afterPersonalEsc.modalStillOpen && afterPersonalEsc.activeTestId === 'personal-copies-trigger',
    `Escape inside personal-copies-popover must close popover, keep modal open, and restore focus to trigger: ${JSON.stringify(afterPersonalEsc)}`,
  );

  // Verify A leads initially (yellow price, bid input disabled so leader cannot self-outbid!)
  const leadingPriceClass = await pageA.locator('[data-testid="detail-main-price"]').getAttribute('class');
  assert.ok(leadingPriceClass?.includes('text-yellow-300'), `Leading price should be yellow: ${leadingPriceClass}`);
  assert.equal(await pageA.locator('[data-testid="bid-amount-input"]').isDisabled(), true, 'Leading bidder input must be disabled');

  // C outbids A to 200 -> A loses lead (price turns white, input enabled), then A enters custom amount 350, then D outbids to 220 -> A's custom 350 stays preserved!
  await controlMutation({ kind: 'bid', actor: 'C', adId: 1, version: 2, amount: 200 });
  await pageA.waitForFunction(() => {
    const inp = document.querySelector('[data-testid="bid-amount-input"]');
    const p = document.querySelector('[data-testid="detail-main-price"]')?.textContent || '';
    return p.includes('200') && inp && !inp.disabled;
  }, { timeout: 8000 });
  const outbidPriceClass = await pageA.locator('[data-testid="detail-main-price"]').getAttribute('class');
  assert.ok(outbidPriceClass?.includes('text-white'), `Outbid price should revert to white: ${outbidPriceClass}`);
  await pageA.locator('[data-testid="bid-amount-input"]').fill('350');
  await controlMutation({ kind: 'bid', actor: 'D', adId: 1, version: 3, amount: 220 });
  await pageA.waitForFunction(() => document.querySelector('[data-testid="detail-main-price"]')?.textContent?.includes('220'), { timeout: 8000 });
  const customAfterOutbid = await pageA.locator('[data-testid="bid-amount-input"]').inputValue();
  assert.equal(customAfterOutbid, '350', 'Custom bid input must be preserved after remote outbid');
  // Capture desktop & mobile auction detail
  await capture(pageA, 'C3-04-auction-detail-desktop', { bloc: 'C3', step: 'Détail enchère + bulles + dépassement + saisie personnalisée', role: 'A', mode: 'souris' });
  await capture(pageA, 'C3-04-auction-detail-mobile', { bloc: 'C3', step: 'Détail enchère à 375px', role: 'A', mode: '375px' }, { width: 375, height: 812 });

  // Close modal via Escape -> verify focus returns to Ad 1 card!
  await pageA.keyboard.press('Escape');
  await pageA.locator('[data-testid="market-detail-modal"]').waitFor({ state: 'detached' });
  await pageA.waitForTimeout(120);
  const focusAfterEsc = await pageA.evaluate(() => document.activeElement?.getAttribute?.('data-ad-id') || null);
  assert.equal(focusAfterEsc, '1', `Escape from detail modal must return focus to Ad 1, got ${focusAfterEsc}`);
  report.c4.keyboardModalReturn = { reachedAd1ByTab, focusAfterEsc };

  // =========================================================================
  // C3.4 + C3.3 (Trade) + C3.5 (Lot comparison) + C4.1/C4.2 (Offer tooltip keyboard & 250ms mouse)
  // =========================================================================
  // Open 16-card Trade Ad 4 as A (participant with personal PENDING offer in section 3 -> auto-expanded!)
  await pageA.locator('[data-ad-id="4"]').click();
  await pageA.locator('[data-testid="trade-detail-content"]').waitFor({ state: 'visible' });

  // Verify 16 cards rendered, hover zoom class present on lot cards, static wishes (no zoom, qty 1 hidden, qty 2 shown)
  const tradeLotAudit = await pageA.evaluate(() => {
    const lotBtns = Array.from(document.querySelectorAll('[data-testid^="trade-lot-card-"]'));
    const hasHoverZoom = lotBtns.some((b) => Boolean(b.querySelector('.hover-zoom')));
    const sectionOrder = Array.from(document.querySelectorAll('[data-testid^="trade-section-"]'))
      .filter((el) => /^trade-section-(VALIDATED|REJECTED|PENDING)$/.test(el.getAttribute('data-testid') || ''))
      .map((el) => {
        const st = el.getAttribute('data-testid').replace('trade-section-', '');
        const toggle = el.querySelector(`[data-testid="trade-section-toggle-${st}"]`);
        const cards = Array.from(el.querySelectorAll('[data-testid^="trade-offer-preview-"]')).map((c) => ({
          id: c.getAttribute('data-testid'),
          mine: c.getAttribute('data-offer-mine'),
          hiddenPill: c.querySelector('[data-testid^="offer-hidden-count-"]')?.textContent?.trim() || null,
        }));
        return { state: st, expanded: toggle?.getAttribute('aria-expanded'), cards };
      });
    return { lotCount: lotBtns.length, hasHoverZoom, sectionOrder };
  });
  assert.equal(tradeLotAudit.lotCount, 16, 'All 16 cards must be rendered in trade detail');
  assert.equal(tradeLotAudit.hasHoverZoom, true, 'Trade lot cards must keep Collection hover-zoom');
  assert.deepEqual(tradeLotAudit.sectionOrder.map((s) => s.state), ['VALIDATED', 'REJECTED', 'PENDING']);
  assert.equal(tradeLotAudit.sectionOrder[0].expanded, 'true', 'VALIDATED section starts expanded');
  assert.equal(tradeLotAudit.sectionOrder[1].expanded, 'false', 'REJECTED section starts collapsed');
  assert.equal(tradeLotAudit.sectionOrder[2].expanded, 'true', 'PENDING section auto-expands because it contains A personal offer');
  assert.equal(tradeLotAudit.sectionOrder[2].cards[0].mine, 'true', 'Personal offer must be placed first in its section');

  // Inspect wishes inside Trade detail: qty 1 hidden, qty 2 shown, static mini cards (no hover-zoom)
  await pageA.locator('[data-testid="trade-left-column"] button[aria-label*="souhaits"]').click();
  await pageA.locator('[data-testid="trade-left-column"] .wishes-popover').waitFor({ state: 'visible' });
  const wishesAudit = await pageA.evaluate(() => {
    const pop = document.querySelector('[data-testid="trade-left-column"] .wishes-popover');
    return {
      hasHoverZoom: Boolean(pop.querySelector('.hover-zoom')),
      miniCount: pop.querySelectorAll('.market-card-thumb--mini').length,
      qtyBadges: Array.from(pop.querySelectorAll('span')).map((s) => s.textContent?.trim()).filter((t) => /^x\d+$/.test(t || '')),
    };
  });
  assert.equal(wishesAudit.hasHoverZoom, false, 'Wishes cards must be static without hover-zoom');
  assert.deepEqual(wishesAudit.qtyBadges, ['x2'], `Only quantity > 1 must show badge (qty 1 hidden, qty 2 shown), got ${JSON.stringify(wishesAudit.qtyBadges)}`);
  await pageA.keyboard.press('Escape');

  // Inspect 16th card (or card #0 which has the short+long techniques!) in Trade detail
  await pageA.locator('[data-testid="trade-lot-card-15"]').scrollIntoViewIfNeeded();
  await pageA.locator('[data-testid="trade-lot-card-15"]').click();
  await pageA.locator('[data-testid="inspected-trade-card"]').waitFor({ state: 'visible' });
  const card16InspectedText = (await pageA.locator('[data-testid="inspected-trade-card"]').textContent()) || '';
  assert.ok(card16InspectedText.includes('Modele Cache 16e'), `16th card must be inspectable: ${card16InspectedText.slice(0, 120)}`);
  await capture(pageA, 'C3-05-trade-16th-card-inspected', { bloc: 'C3', step: 'Lot de 16 cartes consultable jusqu’à la 16e carte', role: 'A', mode: 'souris' });

  // Now inspect card #0 (Mark Evans with short 4-seg & long 100-seg TechniqueLearntDisplay!)
  await pageA.locator('[data-testid="trade-lot-card-0"]').click();
  await pageA.locator('[data-testid="inspected-trade-card"]').waitFor({ state: 'visible' });
  const tradeTechDesk = await inspectTechniqueProgressions(
    pageA,
    '[data-testid="inspected-trade-card"]',
    'C3-06-trade-tech-desktop',
    { bloc: 'C3', role: 'A', mode: 'souris' },
    { width: 1440, height: 900 },
  );
  const tradeTechMob = await inspectTechniqueProgressions(
    pageA,
    '[data-testid="inspected-trade-card"]',
    'C3-07-trade-tech-mobile',
    { bloc: 'C3', role: 'A', mode: '375px' },
    { width: 375, height: 812 },
  );
  report.c3.tradeLotAudit = tradeLotAudit;
  report.c3.wishesAudit = wishesAudit;
  report.c3.tradeTechDesktop = tradeTechDesk;
  report.c3.tradeTechMobile = tradeTechMob;

  for (const tip of [...tradeTechDesk.tooltipChecks, ...tradeTechMob.tooltipChecks]) {
    check(
      `C3_TRADE_TECH_TOOLTIP_${tip.barKind}`,
      tip.exists && tip.opacity >= 0.9 && tip.visibleRatio >= 0.95,
      `Trade inspected card TechniqueLearntDisplay tooltip clipped or hidden: ${JSON.stringify(tip)}`,
    );
  }

  // Test keyboard navigation INTO offer tooltip action buttons (C4.1!)
  const myOfferId = tradeLotAudit.sectionOrder[2].cards[0].id.replace('trade-offer-preview-', '');
  await pageA.locator(`[data-testid="trade-section-toggle-PENDING"]`).focus();
  await pageA.keyboard.press('Tab'); // lands on trade-offer-preview-${myOfferId} -> opens tooltip!
  await pageA.locator(`[data-testid="trade-offer-tooltip-${myOfferId}"]`).waitFor({ state: 'visible' });
  let reachedOfferActionByTab = false;
  const offerTabTrail = [];
  for (let i = 0; i < 6; i++) {
    await pageA.keyboard.press('Tab');
    const info = await pageA.evaluate((oid) => {
      const el = document.activeElement;
      return {
        testid: el?.getAttribute?.('data-testid') || null,
        insideTooltip: Boolean(el?.closest?.(`[data-testid="trade-offer-tooltip-${oid}"]`)),
        tooltipStillOpen: Boolean(document.querySelector(`[data-testid="trade-offer-tooltip-${oid}"]`)),
      };
    }, myOfferId);
    offerTabTrail.push(info);
    if (info.insideTooltip && info.testid?.startsWith('offer-action-')) {
      reachedOfferActionByTab = true;
      break;
    }
  }
  report.c4.keyboardOfferTooltip = { myOfferId, reachedOfferActionByTab, offerTabTrail };
  check(
    'C4_KEYBOARD_OFFER_TOOLTIP_TAB',
    reachedOfferActionByTab,
    `Cannot Tab from trade-offer-preview into offer action buttons inside tooltip! trail=${JSON.stringify(offerTabTrail)}`,
  );

  // Close tooltip if open, then test seller B hovering offer tooltip at 250ms, staying >300ms, and clicking Validate + Accept comparison!
  await pageA.keyboard.press('Escape');

  // Switch to Seller B in Chrome for C3.5 (lot comparison 1440 vs 375) + C4.2 (offer tooltip 250ms transfer + action) + C3.6 (concurrent interruption!)
  await pageB.goto(`${origin}/inazuma/market`, { waitUntil: 'domcontentloaded' });
  await pageB.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });
  await pageB.locator('[data-ad-id="4"]').click();
  await pageB.locator('[data-testid="trade-detail-content"]').waitFor({ state: 'visible' });
  // Expand PENDING section on seller B (since B has no personal offer there, PENDING starts collapsed!)
  assert.equal(await pageB.locator('[data-testid="trade-section-toggle-PENDING"]').getAttribute('aria-expanded'), 'false');
  await pageB.locator('[data-testid="trade-section-toggle-PENDING"]').click();
  await pageB.locator(`[data-testid="trade-offer-preview-${myOfferId}"]`).waitFor({ state: 'visible' });

  // C4.2 Mouse transfer (250ms, stay >300ms) onto offer tooltip then click Validate!
  const offerCardB = pageB.locator(`[data-testid="trade-offer-preview-${myOfferId}"]`);
  const offerBoxB = await offerCardB.boundingBox();
  await pageB.mouse.move(offerBoxB.x + offerBoxB.width / 2, offerBoxB.y + offerBoxB.height / 2);
  const tipB = pageB.locator(`[data-testid="trade-offer-tooltip-${myOfferId}"]`);
  await tipB.waitFor({ state: 'visible' });
  const tipBoxB = await tipB.boundingBox();
  await pageB.mouse.move(5, 5); // leave preview
  await pageB.waitForTimeout(250);
  assert.equal(await tipB.isVisible(), true, 'Offer tooltip must stay open at 250ms');
  await pageB.mouse.move(tipBoxB.x + tipBoxB.width / 2, tipBoxB.y + tipBoxB.height / 2); // enter tooltip!
  await pageB.waitForTimeout(380); // stay > 300ms
  assert.equal(await tipB.isVisible(), true, 'Offer tooltip must remain open >300ms while pointer is inside');
  await capture(pageB, 'C4-05-offer-tooltip-hover-actions', { bloc: 'C4', step: 'Infobulle d’offre rejointe à 250ms et maintenue >300ms avec boutons d’action', role: 'B', mode: 'souris' });

  // Click on offer preview itself (not action) must NOT open any modal
  const beforeModalCount = await pageB.locator('dialog[open]').count();
  await offerCardB.click({ position: { x: 10, y: 10 } });
  assert.equal(await pageB.locator('dialog[open]').count(), beforeModalCount, 'Clicking offer preview must NOT open a detail modal');

  // Re-hover & click Validate (direct action without confirmation!) -> ALSO verify concurrent interruption if A was editing!
  // Open A's edit editor on myOfferId first to prove C3.6 concurrent interruption!
  await pageA.locator(`[data-testid="offer-touch-toggle-${myOfferId}"]`).click();
  await pageA.locator(`[data-testid="offer-action-edit-${myOfferId}"]`).click();
  await pageA.locator('[data-testid="trade-offer-editor"]').waitFor({ state: 'visible' });
  await capture(pageA, 'C3-10-right-side-offer-editor', { bloc: 'C3', step: 'Éditeur d’offre à droite en mode modification', role: 'A', mode: 'souris' });

  // Now B validates myOfferId via hover tooltip -> direct action!
  await pageB.mouse.move(offerBoxB.x + offerBoxB.width / 2, offerBoxB.y + offerBoxB.height / 2);
  await tipB.waitFor({ state: 'visible' });
  await pageB.locator(`[data-testid="offer-action-validate-${myOfferId}"]`).click();
  // Verify A receives concurrent interruption modal immediately!
  await pageA.locator('[data-testid="trade-concurrency-message"]').waitFor({ state: 'visible', timeout: 8000 });
  const concMsg = (await pageA.locator('[data-testid="trade-concurrency-message"]').textContent())?.trim();
  assert.ok(concMsg?.includes('valider'), `Expected validation interruption message: ${concMsg}`);
  await capture(pageA, 'C3-11-concurrent-interruption-modal', { bloc: 'C3', step: 'Interruption concurrente pendant édition d’offre (modale explicative)', role: 'A', mode: 'temps réel spontané' });
  await pageA.locator('[data-testid="confirm-dialog-confirm"]').click();
  await pageA.locator('[data-testid="close-detail"]').click();

  // Now B opens Accept confirmation on the 16-card VALIDATED offer (let's find the 16-card validated offer in VALIDATED section!)
  await pageB.waitForTimeout(300);
  const validated16OfferId = await pageB.evaluate(() => {
    const pill = document.querySelector('[data-testid="trade-section-VALIDATED"] [data-testid^="offer-hidden-count-"]');
    return pill?.getAttribute('data-testid')?.replace('offer-hidden-count-', '') || null;
  });
  assert.ok(validated16OfferId, 'Expected 16-card (+13) offer in VALIDATED section');
  await pageB.locator(`[data-testid="offer-touch-toggle-${validated16OfferId}"]`).click();
  await pageB.locator(`[data-testid="offer-action-accept-${validated16OfferId}"]`).click();
  await pageB.locator('[data-testid="trade-lot-comparison"]').waitFor({ state: 'visible' });

  const measureComparison = async (vp) => {
    await pageB.setViewportSize(vp);
    await pageB.waitForTimeout(160);
    return pageB.evaluate(() => {
      const given = document.querySelector('[data-testid="trade-comparison-given"]');
      const recv = document.querySelector('[data-testid="trade-comparison-received"]');
      const gr = given.getBoundingClientRect();
      const rr = recv.getBoundingClientRect();
      const recvList = recv.querySelector('.overflow-y-auto');
      const recvCards = recv.querySelectorAll('.market-card-thumb--mini');
      const confirmBtn = document.querySelector('[data-testid="confirm-dialog-confirm"]');
      const cancelBtn = document.querySelector('[data-testid="confirm-dialog-cancel"]');
      // Scroll received list to bottom to prove 16th card is accessible
      if (recvList) recvList.scrollTop = recvList.scrollHeight;
      const lastCardRect = recvCards[recvCards.length - 1]?.getBoundingClientRect();
      const listRect = recvList?.getBoundingClientRect();
      const lastCardAccessible = Boolean(lastCardRect && listRect && lastCardRect.bottom <= listRect.bottom + 2);
      return {
        viewport: { width: window.innerWidth, height: window.innerHeight },
        givenTitle: given.querySelector('h3')?.textContent?.trim(),
        receivedTitle: recv.querySelector('h3')?.textContent?.trim(),
        givenCount: given.querySelectorAll('.market-card-thumb--mini').length,
        receivedCount: recvCards.length,
        givenRect: { left: Math.round(gr.left), right: Math.round(gr.right), top: Math.round(gr.top), bottom: Math.round(gr.bottom) },
        receivedRect: { left: Math.round(rr.left), right: Math.round(rr.right), top: Math.round(rr.top), bottom: Math.round(rr.bottom) },
        layout: rr.left >= gr.right - 2 ? 'side-by-side' : (rr.top >= gr.bottom - 2 ? 'stacked-vertical' : 'overlap'),
        lastCardAccessible,
        confirmVisible: Boolean(confirmBtn && confirmBtn.getBoundingClientRect().height > 0),
        cancelVisible: Boolean(cancelBtn && cancelBtn.getBoundingClientRect().height > 0),
      };
    });
  };

  report.c3.lotComparisonDesktop = await measureComparison({ width: 1440, height: 900 });
  assert.equal(report.c3.lotComparisonDesktop.layout, 'side-by-side', 'Desktop comparison must be side-by-side');
  assert.equal(report.c3.lotComparisonDesktop.givenCount, 16);
  assert.equal(report.c3.lotComparisonDesktop.receivedCount, 16);
  assert.equal(report.c3.lotComparisonDesktop.lastCardAccessible, true);
  await capture(pageB, 'C3-08-lot-comparison-desktop', { bloc: 'C3', step: 'Comparaison 16v16 côte à côte (bureau)', role: 'B', mode: 'souris' });

  report.c3.lotComparisonMobile = await measureComparison({ width: 375, height: 812 });
  assert.equal(report.c3.lotComparisonMobile.layout, 'stacked-vertical', 'Record explicit vertical stacking at 375px observed in 10A');
  assert.equal(report.c3.lotComparisonMobile.lastCardAccessible, true);
  assert.equal(report.c3.lotComparisonMobile.confirmVisible, true);
  await capture(pageB, 'C3-08-lot-comparison-mobile', { bloc: 'C3', step: 'Comparaison 16v16 empilée verticalement à 375px (constat 10A)', role: 'B', mode: '375px' }, { width: 375, height: 812 });
  await pageB.setViewportSize({ width: 1440, height: 900 });

  // Abandon accept confirmation (keep trade open for touch test!)
  await pageB.locator('[data-testid="confirm-dialog-cancel"]').click();
  await pageB.locator('[data-testid="close-detail"]').click();

  // =========================================================================
  // C3.6 · PUBLICATION VISUALS (LOCK, COOLDOWN NATIVE TOOLTIP, UP+MAX WISHES, ABANDONED CONFIRM)
  // =========================================================================
  await pageA.locator('[data-testid="tab-PUBLISH"]').click();
  await pageA.locator('button', { hasText: /Échange/i }).first().click();
  // Open card selector ("＋ Carte") and pick model 101 ("Gardien Legendaire": A has 4 copies -> available, locked 🔒, cooldown 🕒!)
  await pageA.locator('button', { hasText: /Carte/i }).first().click();
  await pageA.locator('dialog[open] .card-frame', { hasText: /Gardien Legendaire/i }).first().click();
  await pageA.locator('dialog[open] table tbody tr').first().waitFor({ state: 'visible' });

  const lockCooldownAudit = await pageA.evaluate(() => {
    const rows = Array.from(document.querySelectorAll('dialog[open] table tbody tr'));
    return rows.map((tr) => ({
      text: tr.textContent?.trim(),
      title: tr.getAttribute('title'),
      disabled: tr.getAttribute('aria-disabled'),
    }));
  });
  report.c3.publishLockAndCooldown = lockCooldownAudit;
  assert.ok(lockCooldownAudit.some((r) => r.title?.includes('🔒') && r.disabled === 'true'), `Missing locked copy with 🔒 tooltip: ${JSON.stringify(lockCooldownAudit)}`);
  assert.ok(lockCooldownAudit.some((r) => r.title?.includes('🕒') && r.disabled === 'true'), `Missing cooldown copy with 🕒 native tooltip: ${JSON.stringify(lockCooldownAudit)}`);
  await capture(pageA, 'C3-09-publish-lock-and-cooldown', { bloc: 'C3', step: 'Sélecteur publication : cadenas 🔒 et délai 🕒 avec infobulle native', role: 'A', mode: 'souris' });
  // Select an available copy and close dialog
  await pageA.locator('dialog[open] table tbody tr[aria-disabled="false"]').first().click();
  await pageA.locator('dialog[open] button', { hasText: /Fermer|Valider|Terminer/i }).first().click().catch(() => pageA.keyboard.press('Escape'));

  // Test UP + MAX badges in Wish Editor (superposition + clicking active clears both!)
  await pageA.locator('button', { hasText: /Ajouter un souhait/i }).click();
  await pageA.locator('dialog[open] .card-frame').first().click();
  await pageA.locator('[data-testid="wish-quantity"]').waitFor({ state: 'visible' });
  const upBtn = pageA.locator('dialog[open] button', { hasText: /\bUP\b/ });
  const maxBtn = pageA.locator('dialog[open] button', { hasText: /\bMAX\b/ });
  await upBtn.click();
  await maxBtn.click();
  assert.equal(await upBtn.getAttribute('aria-pressed'), 'true');
  assert.equal(await maxBtn.getAttribute('aria-pressed'), 'true');
  await capture(pageA, 'C3-12-wish-editor-up-max', { bloc: 'C3', step: 'Éditeur de souhait : badges UP et MAX sélectionnés conjointement', role: 'A', mode: 'souris' });
  // Clicking an active badge clears BOTH without touching quantity!
  await pageA.locator('dialog[open] button', { hasText: /^\+$/ }).click();
  assert.equal((await pageA.locator('[data-testid="wish-quantity"]').textContent())?.trim(), '2');
  await upBtn.click();
  assert.equal(await upBtn.getAttribute('aria-pressed'), 'false');
  assert.equal(await maxBtn.getAttribute('aria-pressed'), 'false');
  assert.equal((await pageA.locator('[data-testid="wish-quantity"]').textContent())?.trim(), '2');
  await pageA.locator('dialog[open] button', { hasText: /^Valider$/ }).click();

  // Open publication confirmation then abandon -> form data preserved!
  await pageA.locator('button', { hasText: /Publier l'annonce|Publier/i }).last().click();
  await pageA.locator('[data-testid="confirm-dialog-cancel"]').waitFor({ state: 'visible' });
  await pageA.locator('[data-testid="confirm-dialog-cancel"]').click();
  assert.ok((await pageA.locator('[data-testid="tab-PUBLISH"]').getAttribute('aria-selected')) === 'true', 'Abandoned publish confirmation keeps user on Publish tab with form intact');

  // Verify PlayerCardDetail on /inazuma/collection/me (other page non-regression for TechniqueLearntDisplay!)
  await pageA.goto(`${origin}/inazuma/collection/me`, { waitUntil: 'domcontentloaded' });
  await pageA.locator('.player-grid').first().waitFor({ state: 'visible' });
  await pageA.locator('.player-grid >> text=Gardien').first().click();
  await pageA.locator('.detail-layout').waitFor({ state: 'visible' });
  const row101 = pageA.locator('tr[data-instance-id="101"]');
  await row101.waitFor({ state: 'visible' });
  await row101.click();
  await pageA.locator('.technique-list > *').first().waitFor({ state: 'visible' });
  await pageA.locator('.technique-list > *').first().click();
  await pageA.locator('.learning-panel .technique-mastery-display').waitFor({ state: 'visible' });
  const collTechLoc = pageA.locator('.learning-panel .technique-mastery-display').first();
  const collBox = await collTechLoc.boundingBox();
  await pageA.mouse.move(collBox.x + 12, collBox.y + collBox.height / 2);
  await pageA.waitForTimeout(240);
  const collTipVisible = await pageA.evaluate(() => {
    const tip = document.querySelector('.learning-panel .custom-tooltip') || document.querySelector('[data-technique-tooltip="true"]');
    if (!tip) return false;
    const st = getComputedStyle(tip);
    const r = tip.getBoundingClientRect();
    return parseFloat(st.opacity) >= 0.9 && r.width > 10 && r.height > 10;
  });
  report.c3.collectionPlayerCardDetailTooltip = collTipVisible;
  assert.equal(collTipVisible, true, 'TechniqueLearntDisplay tooltip must work cleanly on Collection PlayerCardDetail');
  await capture(pageA, 'C3-13-collection-detail-non-regression', { bloc: 'C3', step: 'Non-régression TechniqueLearntDisplay dans Collection / PlayerCardDetail', role: 'A', mode: 'souris' });

  // =========================================================================
  // C4.3 · REAL EMULATED TOUCH CONTEXT AT 375x812 (hasTouch: true, isMobile: true, REAL .tap() & TOUCH SCROLL!)
  // =========================================================================
  const touchB = await createContext('B-touch', idB, tokenB, {
    viewport: { width: 375, height: 812 },
    hasTouch: true,
    isMobile: true,
  });
  const tPage = touchB.page;
  try {
    await tPage.goto(`${origin}/inazuma/home`, { waitUntil: 'domcontentloaded' });
    await tPage.locator('[data-testid="home-market-button"]').waitFor({ state: 'visible' });
    const postBeforeTouchBrowse = httpLog.filter((h) => h.session === 'B' && h.method === 'POST').length;

    // 1) Real touch tap on Home Market button
    await tPage.locator('[data-testid="home-market-button"]').tap();
    await tPage.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });
    assert.ok(tPage.url().includes('/inazuma/market'));

    // 2) Real touch tap on wishes icon on Ad 4 (must open wishes, NOT open ad detail, ZERO POSTs!)
    const ad4WishesBtn = tPage.locator('[data-ad-id="4"] button[aria-label*="souhaits"]');
    await ad4WishesBtn.scrollIntoViewIfNeeded();
    await ad4WishesBtn.tap();
    await tPage.locator('[data-ad-id="4"] .wishes-popover').waitFor({ state: 'visible' });
    assert.equal(await tPage.locator('[data-testid="market-detail-modal"]').count(), 0, 'Tapping wishes icon must NOT open ad detail');
    await capture(tPage, 'C4-06-touch-wishes-375', { bloc: 'C4', step: 'Tactile émulé 375px : tap souhaits sans ouverture de fiche', role: 'B', mode: 'tactile émulé' });
    // Dismiss wishes cleanly by tapping the wishes icon toggle again (never blindly tapping an ad card!)
    await ad4WishesBtn.tap();
    await tPage.locator('[data-ad-id="4"] .wishes-popover').waitFor({ state: 'detached' });

    // 3) Real touch tap on 16-card Trade Ad 4 -> open detail -> touch scroll to 16th card -> tap 16th card!
    await tPage.locator('[data-ad-id="4"]').tap();
    await tPage.locator('[data-testid="trade-detail-content"]').waitFor({ state: 'visible' });

    // Touch-scroll inside modal down to card #16 (real scroll/touch gesture)
    const card16Touch = tPage.locator('[data-testid="trade-lot-card-15"]');
    await card16Touch.scrollIntoViewIfNeeded();
    await card16Touch.tap();
    await tPage.locator('[data-testid="inspected-trade-card"]').waitFor({ state: 'visible' });
    assert.ok((await tPage.locator('[data-testid="inspected-trade-card"]').textContent())?.includes('Modele Cache 16e'));
    await capture(tPage, 'C4-07-touch-16th-card-375', { bloc: 'C4', step: 'Tactile émulé 375px : défilement et inspection de la 16e carte', role: 'B', mode: 'tactile émulé' });

    // Verify ZERO POST transactions occurred during all touch consultation gestures!
    const postAfterTouchConsult = httpLog.filter((h) => h.session === 'B' && h.method === 'POST').length;
    assert.equal(postAfterTouchConsult, postBeforeTouchBrowse, 'ZERO transactions must be triggered by touch consultation gestures');

    // 4) Real touch tap on offer touch toggle -> tap Accept -> tap Confirm (real transaction!)
    const offerToggleTouch = tPage.locator(`[data-testid="offer-touch-toggle-${validated16OfferId}"]`);
    await offerToggleTouch.scrollIntoViewIfNeeded();
    await offerToggleTouch.tap();
    await tPage.locator(`[data-testid="trade-offer-tooltip-${validated16OfferId}"]`).waitFor({ state: 'visible' });
    await capture(tPage, 'C4-08-touch-offer-tooltip-375', { bloc: 'C4', step: 'Tactile émulé 375px : infobulle offre et boutons d’action', role: 'B', mode: 'tactile émulé' });
    await tPage.locator(`[data-testid="offer-action-accept-${validated16OfferId}"]`).tap();
    await tPage.locator('[data-testid="trade-lot-comparison"]').waitFor({ state: 'visible' });
    await tPage.locator('[data-testid="confirm-dialog-confirm"]').tap();
    await tPage.locator('[data-testid="market-detail-modal"]').waitFor({ state: 'detached', timeout: 8000 });

    const postAfterTouchAccept = httpLog.filter((h) => h.session === 'B' && h.method === 'POST').length;
    assert.ok(postAfterTouchAccept > postAfterTouchConsult, 'Real touch confirmation must execute the server trade acceptance');
    report.c4.touchEmulated375 = {
      consultPostDelta: postAfterTouchConsult - postBeforeTouchBrowse,
      acceptPostDelta: postAfterTouchAccept - postAfterTouchConsult,
      card16Inspected: true,
      acceptedViaTouch: true,
    };
  } finally {
    await touchB.ctx.close().catch(() => {});
  }

  // =========================================================================
  // C4.5 · STACKED TOASTS (REAL LIVE EVENTS ON DESKTOP & 375px)
  // =========================================================================
  await pageA.goto(`${origin}/inazuma/market`, { waitUntil: 'domcontentloaded' });
  await pageA.locator('[data-testid="market-grid"]').waitFor({ state: 'visible' });
  await pageA.waitForTimeout(250);
  // Trigger two real simultaneous live events for A: D submits offer on A's Trade Ad 5 + B cancels Auction Ad 1 (where A bid)!
  await controlMutation({ kind: 'create_offer', actor: 'D', adId: 5, adVersion: 2, cardId: 401 });
  await controlMutation({ kind: 'cancel_auction', adId: 1, version: 4 });
  await pageA.waitForFunction(() => document.querySelectorAll('[data-testid^="market-toast-"]').length >= 2, { timeout: 8000 });
  const toastCount = await pageA.locator('[data-testid^="market-toast-"]').count();
  report.c4.stackedToastsObserved = toastCount;
  assert.ok(toastCount >= 2, `Expected >= 2 stacked toasts, got ${toastCount}`);
  await capture(pageA, 'C4-10-toasts-desktop', { bloc: 'C4', step: 'Avis empilés bureau (2 avis en direct)', role: 'A', mode: 'temps réel spontané' });
  await capture(pageA, 'C4-10-toasts-mobile', { bloc: 'C4', step: 'Avis empilés 375px (2 avis en direct)', role: 'A', mode: '375px' }, { width: 375, height: 812 });

  assert.equal(pageErrors.length, 0, `Page errors: ${JSON.stringify(pageErrors)}`);
  assert.equal(consoleErrors.length, 0, `Console errors: ${JSON.stringify(consoleErrors)}`);

  writeFileSync(resolve(auditDir, 'c3-c4-proof.json'), JSON.stringify({
    report,
    httpCount: httpLog.length,
    sseCount: sseLog.length,
    visualsIndex,
  }, null, 2));

  if (report.failures.length > 0) {
    console.log('10C_C3_C4_FAILURES=' + JSON.stringify(report.failures));
    process.exit(1);
  }
  console.log('10C_C3_C4_OK');
} finally {
  await deskA.ctx.close().catch(() => {});
  await deskB.ctx.close().catch(() => {});
  await browser.close().catch(() => {});
  await server.close().catch(() => {});
}
