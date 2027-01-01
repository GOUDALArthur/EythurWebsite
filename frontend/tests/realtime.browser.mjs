// Lot 09: REAL dual-instance Chrome -> Ktor Netty #1 & #2 -> PostgreSQL 17.12 integration proof.
// Four isolated Chrome sessions across TWO independent Ktor Netty instances sharing PostgreSQL LISTEN/NOTIFY:
// - Alpha (Seller)        -> Ktor Instance 1
// - Beta Device 1 (Buyer) -> Ktor Instance 2  (cross-instance real SSE!)
// - Beta Device 2 (Same)  -> Ktor Instance 1  (two devices same account!)
// - Delta (Unauthorized)  -> Ktor Instance 2  (strict privacy guard!)
//
// STRICT PROOF RULE: During propagation windows, this test NEVER calls syncMarket(), NEVER injects
// synthetic events, NEVER reloads, and NEVER clicks Actualiser to provoke the expected update!
import { createServer } from 'vite';
import http from 'node:http';
import { createRequire } from 'node:module';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import assert from 'node:assert/strict';

const require = createRequire(import.meta.url);
const pwPath = process.env.PLAYWRIGHT_CORE_PATH || 'playwright-core';
const { chromium } = require(pwPath);

const port1 = process.env.MARKET_KTOR_PORT_1;
const port2 = process.env.MARKET_KTOR_PORT_2;
assert.ok(port1 && /^[0-9]+$/.test(port1), 'MARKET_KTOR_PORT_1 required');
assert.ok(port2 && /^[0-9]+$/.test(port2), 'MARKET_KTOR_PORT_2 required');

const visualDir = process.env.MARKET_LOT09_VISUALS_DIR
  ? resolve(process.env.MARKET_LOT09_VISUALS_DIR)
  : resolve('../docs/marche/marche-lot-09/visuels-tmp');
mkdirSync(visualDir, { recursive: true });

const assetsRoot = resolve('../backend-root/inazuma-tcg/src/main/resources/images/inz-tcg');

const stdinLines = readFileSync(0, 'utf8').trim().split(/\r?\n/).map((s) => s.trim());
const [tokenAlpha, tokenBeta, tokenGamma, tokenDelta, tokenFifth, idAlpha, idBeta, idGamma, idDelta] = stdinLines;
assert.ok(tokenAlpha && tokenBeta && tokenGamma && tokenDelta && tokenFifth, '5 synthetic JWTs required');

const vitePort = 5496;
const server = await createServer({
  server: { host: '127.0.0.1', port: vitePort, strictPort: true, ws: false, hmr: false },
  plugins: [
    {
      name: 'lot09-ktor-streaming-proxy',
      configureServer(viteServer) {
        viteServer.middlewares.use((req, res, next) => {
          const match = /^\/ktor(1|2)(\/api\/.*)$/.exec(req.url || '');
          if (!match) return next();
          const targetPort = match[1] === '1' ? Number(port1) : Number(port2);
          const targetPath = match[2];
          const headers = { ...req.headers, host: `127.0.0.1:${targetPort}` };
          const upstream = http.request(
            {
              hostname: '127.0.0.1',
              port: targetPort,
              path: targetPath,
              method: req.method,
              headers,
            },
            (upRes) => {
              res.writeHead(upRes.statusCode || 502, upRes.headers);
              if (typeof res.flushHeaders === 'function') res.flushHeaders();
              upRes.on('data', (chunk) => {
                res.write(chunk);
              });
              upRes.on('end', () => res.end());
            },
          );
          upstream.on('error', () => {
            if (!res.headersSent) res.writeHead(502);
            res.end();
          });
          res.on('close', () => {
            if (!res.writableEnded) upstream.destroy();
          });
          req.pipe(upstream);
        });
      },
    },
    {
      name: 'lot09-realtime-fixture',
      enforce: 'pre',
      transform(code,id) {
        if (!id.endsWith('/views/Market.vue') || !code.includes("import MarketRecapDialog from")) return;
        return code.replace(/import MarketRecapDialog from (['"][^'"]+['"]);?/, (_,path) =>
          "import {defineAsyncComponent} from 'vue'; const MarketRecapDialog=defineAsyncComponent(async()=>{await window.__mountGate;return (await import("+path+")).default;});");
      },
      load(id) {
        if (id.endsWith('/lib/api/api.ts')) {
          return `
export class ApiError extends Error {
  status;
  code;
  constructor(message, status, code) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
  }
}
export async function apiCall(endpoint, options = {}) {
  return window.__marketApi(endpoint, options);
}
`;
        }
        if (id.endsWith('/modules/auth/stores/authStore.ts')) {
          return `
import { defineStore } from 'pinia';
import { ref, computed } from 'vue';
export const useAuthStore = defineStore('auth', () => {
  const user = ref(window.__initialAuthUser ?? null);
  const isAuthenticated = computed(() => !!user.value);
  const signOut = async () => { user.value = null; };
  const setTestUser = (id) => { user.value = id ? { id } : null; };
  window.__setTestUser = setTestUser;
  return { user, isAuthenticated, signOut, setTestUser };
});
`;
        }
      },
    },
  ],
});
await server.listen();

async function callKtor(port, token, endpoint, options = {}) {
  const response = await fetch(`http://127.0.0.1:${port}/api${endpoint}`, {
    method: options.method || 'GET',
    body: options.body,
    headers: {
      Authorization: 'Bearer ' + token,
      'Content-Type': 'application/json',
    },
    redirect: 'error',
  });
  const text = await response.text();
  const body = text ? JSON.parse(text) : {};
  return { status: response.status, raw: text, body };
}

async function advanceClock(port, offsetSeconds, sweep = false) {
  const response = await fetch(`http://127.0.0.1:${port}/test-control/clock`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ offsetSeconds, sweep }),
  });
  assert.equal(response.status, 200);
  return response.json();
}

async function getMetrics(port) {
  const response = await fetch(`http://127.0.0.1:${port}/test-control/metrics`);
  assert.equal(response.status, 200);
  return response.json();
}

const browser = await chromium.launch({
  channel: 'chrome',
  args: [
    '--disable-background-networking',
    '--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1',
    '--no-proxy-server',
  ],
});

const visualsIndex = [];
const pageErrors = [];
const consoleErrors = [];
const timeline = [];
const sseAuditLog = [];
const httpAudit = {};
const phases = [];
const mark = step => phases.push({step, nodeMs: Date.now()});
async function snapshot(session, page) {
  httpAudit[session] = await page.evaluate(() => window.__httpCalls.map(c => ({
    ...c, endpoint: c.endpoint.split('?')[0].replace(/users\/[^/]+/, 'users/self'),
  })));
}

async function assertNoOverflow(page, label) {
  const overflow = await page.evaluate(() => {
    const doc = document.documentElement;
    const modal = document.querySelector('[data-testid="market-detail-modal"]');
    return {
      docOverflow: doc.scrollWidth - window.innerWidth,
      modalOverflow: modal ? modal.scrollWidth - modal.clientWidth : 0,
    };
  });
  assert.ok(
    overflow.docOverflow <= 2 && overflow.modalOverflow <= 2,
    `Horizontal overflow on ${label}: ${JSON.stringify(overflow)}`,
  );
}

async function captureDesktopAndMobile(page, baseName, info) {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.waitForTimeout(120);
  await assertNoOverflow(page, `${baseName}-desktop`);
  const desk = `${baseName}-desktop.png`;
  await page.screenshot({ path: resolve(visualDir, desk) });
  visualsIndex.push({ file: desk, viewport: '1440x900', nature: 'real-ktor-pg', ...info });

  await page.setViewportSize({ width: 375, height: 812 });
  await page.waitForTimeout(120);
  await assertNoOverflow(page, `${baseName}-mobile`);
  if (baseName.startsWith('R04')) {
    assert.ok(await page.locator('[data-testid="market-toast-cancelled"]').isVisible());
    assert.ok(await page.locator('[data-toast-id]:visible').count() >= 2);
    for (const selector of ['.actions .gold', '.actions button:last-child', 'header input']) {
      assert.ok(await page.locator('.editor ' + selector).evaluate(el => {
        const r = el.getBoundingClientRect();
        return r.width > 80 && r.left >= 0 && r.right <= innerWidth &&
          el.contains(document.elementFromPoint(r.x + r.width/2, r.y + r.height/2));
      }), selector);
    }
  }
  const mob = `${baseName}-mobile.png`;
  await page.screenshot({ path: resolve(visualDir, mob) });
  visualsIndex.push({ file: mob, viewport: '375x812', nature: 'real-ktor-pg', ...info });

  await page.setViewportSize({ width: 1440, height: 900 });
  await page.waitForTimeout(80);
}

async function createRealSession(label, userId, token, ktorPort, startRoute = '/inazuma/market') {
  const ctx = await browser.newContext({
    viewport: { width: 1440, height: 900 },
    hasTouch: true,
    reducedMotion: 'reduce',
  });
  const page = await ctx.newPage();
  page.setDefaultTimeout(12000);
  page.on('pageerror', (e) => {
    pageErrors.push(`[${label}] ${e.message}`);
    console.error(`[pageerror:${label}]`, e);
  });
  page.on('console', (msg) => {
    if (msg.type() === 'error') {
      const txt = msg.text();
      if (txt.includes('[vite]') || txt.includes(`ws://127.0.0.1:${vitePort}`)) return;
      consoleErrors.push(`[${label}] ${txt}`);
      console.error(`[console.error:${label}]`, txt);
    }
  });

  await page.route('**/realtime-fixture.html*', (r) =>
    r.fulfill({
      contentType: 'text/html',
      body: '<!doctype html><html lang="fr"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"></head><body class="bg-gray-900 text-white"><div id="app"></div></body></html>',
    }),
  );
  await page.route('**/images/inz-tcg/**', (route) => {
    const url = new URL(route.request().url());
    const rel = url.pathname.replace(/^\/images\/inz-tcg\//, '');
    return route.fulfill({ path: resolve(assetsRoot, rel) });
  });

  await page.exposeFunction('recordSseFrame', (entry) => {
    sseAuditLog.push({ session: label, ktorPort, ...entry });
  });

  await page.goto(`http://127.0.0.1:${vitePort}/realtime-fixture.html`);
  await page.evaluate(
    async ({ uid, jwt, port, ktorPort1, route }) => {
      window.__switchFixtureAccount = (id,token) => { jwt=token; window.__setTestUser(id); };
      window.__initialAuthUser = { id: uid };
      window.__httpCalls = [];
      await import('/src/lib/styles/style.css');
      const origin = location.origin;
      const img = (rel) => `${origin}/images/inz-tcg/${rel}`;
      const ktorSlot = port === ktorPort1 ? 'ktor1' : 'ktor2';
      const ktorBase = `${origin}/${ktorSlot}/api`;

      // REAL browser fetch() to Ktor SSE stream — zero mock, zero injection!
      window.__marketStreamFetch = async (endpoint, init) => {
        if (window.__gate) await window.__gate;
        const cut = new AbortController();
        window.__cut = () => {
          window.__gate = new Promise(resolve => { window.__resume = resolve; });
          cut.abort();
        };
        const res = await fetch(`${ktorBase}${endpoint}`, {

          ...init,
          signal: AbortSignal.any([init.signal, cut.signal]),
          headers: {
            ...(init.headers || {}),
            Authorization: 'Bearer ' + jwt,
            Accept: 'text/event-stream',
          },
        });
        if (!res.ok || !res.body) return res;
        // Tee stream ONLY for passive observation/latency logging without altering a single byte!
        const [forApp, forAudit] = res.body.tee();
        (async () => {
          const reader = forAudit.getReader();
          const dec = new TextDecoder('utf-8');
          let buf = '';
          try {
            while (true) {
              const { done, value } = await reader.read();
              if (done) break;
              buf += dec.decode(value, { stream: true });
              let idx;
              while ((idx = buf.indexOf('\n\n')) !== -1) {
                const block = buf.slice(0, idx);
                buf = buf.slice(idx + 2);
                const dataLine = block.split('\n').find((l) => l.startsWith('data:'));
                const bytes = new TextEncoder().encode(block + '\n\n').length;
                if (!dataLine) window.recordSseFrame({ rxMs: Date.now(), bytes, keepalive: true });
                if (dataLine) {
                  try {
                    const parsed = JSON.parse(dataLine.slice(5).trim());
                    window.recordSseFrame({ rxMs: Date.now(), bytes, payload: parsed });
                  } catch {}
                }
              }
            }
          } catch {}
        })();
        return new Response(forApp, { status: res.status, headers: res.headers });
      };

      // REAL HTTP calls to Ktor for all /inazuma/market/*, /inazuma/lineups/*, /inazuma/users/* endpoints!
      window.__marketApi = async (endpoint, options = {}) => {
        if (
          endpoint.startsWith('/inazuma/market/') ||
          endpoint === '/inazuma/users/me/initialize' ||
          endpoint.startsWith('/inazuma/lineups') ||
          /^\/inazuma\/users\/[^/]+\/cards\/players/.test(endpoint) ||
          /^\/inazuma\/users\/[^/]+\/players\/cards/.test(endpoint)
        ) {
          if (endpoint.endsWith('/notices/ack')) (window.__ackAttempts ??= []).push(JSON.parse(options.body).ids);
          if (window.__ackBarrier && endpoint.endsWith('/notices/ack')) {
            window.__submitted = JSON.parse(options.body).ids;
            await window.__ackBarrier;
          }
          const t0 = Date.now();
          const res = await fetch(`${ktorBase}${endpoint}`, {
            method: options.method || 'GET',
            body: options.body,
            headers: {
              Authorization: 'Bearer ' + jwt,
              'Content-Type': 'application/json',
            },
            signal: options.signal,
          });
          const text = await res.text();
          if (endpoint.endsWith('/inventory') && window.__inventoryGate) {
            window.__inventoryWaiting = true;
            await window.__inventoryGate;
          }
          window.__httpCalls.push({
            endpoint,
            method: options.method || 'GET',
            status: res.status,
            bytes: new TextEncoder().encode(text).length,
            started: t0,
            requestBytes: new TextEncoder().encode(options.body || '').length,
            ids: endpoint.endsWith('/notices/ack') ? JSON.parse(options.body).ids : undefined,
            ms: Date.now() - t0,
            at: Date.now(),
          });
          if (window.__failInventory && endpoint.endsWith('/inventory')) {
            window.__failInventory=false;
            throw new TypeError('Controlled inventory response loss');
          }
          if (window.__loseAck && endpoint.endsWith('/notices/ack') && res.ok) {
            window.__loseAck = false;
            window.__lostAfterSuccess = true;
            throw new TypeError('Controlled post-commit response loss');
          }
          if (!res.ok) {
            let msg = 'Opération indisponible';
            let code;
            try {
              const j = JSON.parse(text);
              msg = j.error || msg;
              code = j.code;
            } catch {}
            const { ApiError } = await import('/src/lib/api/api.ts');
            throw new ApiError(msg, res.status, code);
          }
          const { parseInazuma } = await import('/src/modules/inazuma-tcg/utils/exactInteger.ts');
          return text ? parseInazuma(text) : {};
        }

        // Static non-market reference catalog fixtures (players, elements, positions, rarities, teams, techniques, boosters)
        if (endpoint === '/inazuma/players') {
          return [
            { id: 1, nickname: 'Joueur Test', description: 'Base', endurance: 80, energy: 80, recovery: 80, fight: 3, combativeness: 3, ardor: 3, positionId: 1, secondPositionId: null, player: { id: 1, name: 'Test', elementId: 1 }, techniquesIds: [1] },
            { id: 2, nickname: 'Capitaine', description: 'Gardien de Raimon', endurance: 95, energy: 92, recovery: 90, fight: 5, combativeness: 5, ardor: 5, positionId: 4, secondPositionId: 3, player: { id: 2, name: 'Mark Evans', elementId: 2 }, techniquesIds: [1, 2] },
            { id: 3, nickname: 'Attaquant de Feu', description: 'Buteur', endurance: 88, energy: 90, recovery: 85, fight: 5, combativeness: 4, ardor: 5, positionId: 1, secondPositionId: 2, player: { id: 3, name: 'Axel Blaze', elementId: 1 }, techniquesIds: [1] },
            { id: 4, nickname: 'Stratege', description: 'Meneur', endurance: 84, energy: 86, recovery: 82, fight: 4, combativeness: 4, ardor: 4, positionId: 2, secondPositionId: 3, player: { id: 4, name: 'Jude Sharp', elementId: 3 }, techniquesIds: [1] },
          ];
        }
        if (endpoint === '/inazuma/elements') {
          return [
            { id: 1, label: 'Feu', imageUrl: img('teams/raimon.png') },
            { id: 2, label: 'Air', imageUrl: img('teams/royal-academy.png') },
            { id: 3, label: 'Bois', imageUrl: img('teams/raimon.png') },
          ];
        }
        if (endpoint === '/inazuma/positions') {
          return [
            { id: 1, label: 'ATT' },
            { id: 2, label: 'MIL' },
            { id: 3, label: 'DEF' },
            { id: 4, label: 'GAR' },
          ];
        }
        if (endpoint === '/inazuma/cards/rarities') {
          return [
            { id: 1, label: 'C', level: 1, fusionCost: 20 },
            { id: 2, label: 'R', level: 2, fusionCost: 10 },
            { id: 3, label: 'SR', level: 3, fusionCost: 5 },
            { id: 4, label: 'SSR', level: 4, fusionCost: 2 },
            { id: 5, label: 'UR', level: 5, fusionCost: 1 },
          ];
        }
        if (endpoint === '/inazuma/teams') {
          return [
            { id: 1, name: 'Test Team', logo: img('teams/raimon.png'), isReal: true },
            { id: 2, name: 'Raimon', logo: img('teams/raimon.png'), isReal: true },
            { id: 3, name: 'Inazuma Japon', logo: img('teams/royal-academy.png'), isReal: true },
          ];
        }
        if (endpoint === '/inazuma/techniques') {
          return [
            { id: 1, name: 'Tornade de Feu', power: 92, elementId: 1, typeId: 1, masteryId: 1, learningTokenCost: 10 },
            { id: 2, name: 'Main Magique', power: 98, elementId: 2, typeId: 1, masteryId: 1, learningTokenCost: 15 },
          ];
        }
        if (endpoint === '/inazuma/techniques/masteries') {
          return [{ id: 1, stepOne: 5, stepTwo: 10 }];
        }
        if (endpoint === '/inazuma/techniques/types') {
          return [{ id: 1, label: 'Tir', imageUrl: img('tokens/training-token.png') }];
        }
        if (endpoint === '/inazuma/boosters') {
          return [];
        }
        if (endpoint.startsWith('/inazuma/cards/players') || endpoint.startsWith('/inazuma/players/cards')) {
          return [
            { id: 5000000001, title: 'Joueur Base', general: 80, strike: 80, attack: 80, defense: 80, speed: 80, physical: 80, agility: 80, imageUrl: '/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png', isAvailable: true, canBeFullArt: false, playerId: 1, rarityId: 1, teams: [{ teamId: 1, teamOrder: 1 }], techniquesIds: [1] },
            { id: 101, title: 'Gardien Legendaire', general: 90, strike: 90, attack: 90, defense: 90, speed: 90, physical: 90, agility: 90, imageUrl: '/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png', isAvailable: true, canBeFullArt: true, playerId: 2, rarityId: 5, teams: [{ teamId: 2, teamOrder: 1 }], techniquesIds: [1, 2] },
            { id: 102, title: 'Tornade de Feu', general: 88, strike: 95, attack: 92, defense: 75, speed: 90, physical: 82, agility: 90, imageUrl: '/images/inz-tcg/cards/l_attaquant_de_feu_fullart.jpg', isAvailable: true, canBeFullArt: true, playerId: 3, rarityId: 4, teams: [{ teamId: 2, teamOrder: 1 }], techniquesIds: [1] },
            { id: 103, title: 'Meneur de Genie', general: 86, strike: 80, attack: 88, defense: 82, speed: 88, physical: 84, agility: 92, imageUrl: '/images/inz-tcg/cards/le_capitaine_fullart.jpg', isAvailable: true, canBeFullArt: false, playerId: 4, rarityId: 3, teams: [{ teamId: 3, teamOrder: 1 }], techniquesIds: [1] },
            { id: 104, title: 'Ouragan', general: 82, strike: 80, attack: 82, defense: 80, speed: 84, physical: 80, agility: 84, imageUrl: '/images/inz-tcg/cards/meneur_de_genie_fullart.jpg', isAvailable: true, canBeFullArt: false, playerId: 2, rarityId: 2, teams: [{ teamId: 2, teamOrder: 1 }], techniquesIds: [1] },
          ];
        }
        if (endpoint.startsWith('/inazuma/techniques/cards') || endpoint.startsWith('/inazuma/cards/techniques') || endpoint.includes('/recent') || endpoint.includes('/appearances')) {
          return [];
        }
        return {};
      };

      const InazumaLayout = (await import('/src/modules/inazuma-tcg/views/InazumaLayout.vue')).default;
      const Home = (await import('/src/modules/inazuma-tcg/views/Home.vue')).default;
      const Market = (await import('/src/modules/inazuma-tcg/views/Market.vue')).default;
      const Collection = (await import('/src/modules/inazuma-tcg/views/Collection.vue')).default;
      const LineupEditor = (await import('/src/modules/inazuma-tcg/views/LineupEditor.vue')).default;
      const { useMarketRealtimeStore } = await import('/src/modules/inazuma-tcg/stores/marketRealtimeStore.ts');
      const { useMarketStore } = await import('/src/modules/inazuma-tcg/stores/marketStore.ts');
      const dep = (name) =>
        import(performance.getEntriesByType('resource').find((r) => r.name.includes('/' + name + '.js?')).name);
      const { createApp, h } = await dep('vue');
      const { createPinia } = await dep('pinia');
      const { createRouter, createMemoryHistory, RouterView } = await dep('vue-router');

      const router = createRouter({
        history: createMemoryHistory(),
        routes: [
          {path:'/outside',component:{render:()=>h('main','Hors module')}},
          {
            path: '/inazuma',
            component: InazumaLayout,
            children: [
              { path: 'home', name: 'InazumaHome', component: Home },
              { path: 'market', name: 'InazumaMarket', component: Market },
              { path: 'collection/me', name: 'InazumaMyCollection', component: Collection },
              { path: 'teambuilder/:id', name: 'InazumaLineupEditor', component: LineupEditor },
            ],
          },
        ],
      });
      await router.push(route);
      await router.isReady();

      const pinia = createPinia();
      const app = createApp({ render: () => h(RouterView) });
      app.use(pinia);
      app.use(router);
      app.mount('#app');

      window.__router = router;
      window.__realtimeStore = useMarketRealtimeStore();
      window.__marketStore = useMarketStore();
    },
    { uid: userId, jwt: token, port: ktorPort, ktorPort1: port1, route: startRoute },
  );

  // Wait for REAL SSE connection to establish!
  await page.waitForFunction(() => window.__realtimeStore?.status === 'connected', null, { timeout: 10000 });
  return { ctx, page };
}

try {
  // Open 3 active sessions across TWO Ktor instances (Alpha on Ktor #1, Beta on Ktor #2, Delta on Ktor #2)!
  // Beta Device 2 will connect later for Journey 3 (offline result + cross-device ack).
  const alpha = await createRealSession('Alpha-Ktor1', idAlpha, tokenAlpha, port1, '/inazuma/market');
  const beta = await createRealSession('Beta1-Ktor2', idBeta, tokenBeta, port2, '/inazuma/market');
  const delta = await createRealSession('Delta-Ktor2', idDelta, tokenDelta, port2, '/inazuma/market');

  // Verify initial grid loaded on all 3 sessions
  await alpha.page.locator('[data-ad-id="1"]').waitFor({ state: 'visible' });
  await beta.page.locator('[data-ad-id="1"]').waitFor({ state: 'visible' });
  await delta.page.locator('[data-ad-id="1"]').waitFor({ state: 'visible' });

  // =========================================================================
  const grid = await createRealSession('Grid', idDelta, tokenDelta, port2, '/inazuma/market');
  const g = grid.page;
  const fav = g.locator('[data-ad-id="1"] [data-testid="favorite-toggle"]');
  await fav.click();
  await g.waitForFunction(() => document.querySelector('[data-ad-id="1"] [aria-pressed="true"]'));
  await g.locator('[data-testid="tab-FAVORITES"]').click();
  await g.waitForFunction(() => window.__marketStore.tabMemory.FAVORITES.slots.some(s => s.id === '1'));
  await g.locator('[data-testid="tab-MARKET"]').click();
  await g.locator('[data-testid="toggle-filters"]').click();
  await g.locator('[data-testid="filters-panel"]').getByRole('button',{name:'Enchères', exact:true}).click();
  await g.waitForFunction(() => window.__marketStore.filters.type === 'AUCTION' &&
    document.querySelectorAll('[data-ad-id]').length === 24 && !document.querySelector('[data-ad-id="2"]'));
  for (const n of [48, 54]) {
    await g.evaluate(() => document.querySelector('[data-testid="market-load-more"]')?.click());
    await g.waitForFunction(n => document.querySelectorAll('[data-ad-id]').length >= n, n, {timeout:5000});
  }
  await g.locator('[data-ad-id="40"]').evaluate(el => el.scrollIntoView({block:'center',behavior:'instant'}));
  const position = () => g.evaluate(() => ({
    ids: [...document.querySelector('[data-testid="market-grid"]').children].map(el => el.dataset.adId || el.dataset.neutralAdId),
    y: scrollY, top: document.querySelector('[data-ad-id="40"]').getBoundingClientRect().top,
    sort: window.__marketStore.sorts.MARKET, filter: window.__marketStore.filters.type,
  }));
  const initialGrid = await position();
  assert.ok(initialGrid.y > 0);
  assert.equal(initialGrid.ids.length, 54);
  const state5 = () => window.__marketStore.tabMemory.MARKET.slots.find(s => s.id === '5').ad.state;
  assert.equal(await g.evaluate(state5), 'SCHEDULED');
  const op = (await callKtor(port1,tokenAlpha,'/inazuma/market/operations',{method:'POST',body:'{}'})).body.operationId;
  const added = await callKtor(port1, tokenAlpha, '/inazuma/market/auctions', {method:'POST',
    body:JSON.stringify({operationId:op,cards:['116'],durationMinutes:180,anonymous:false,startingPrice:'20',reservePrice:'20',autoReject:true})});
  assert.equal(added.status,200,added.raw);
  await g.locator('[data-testid="market-pending-refresh"]').waitFor({state:'visible', timeout:5000});
  await advanceClock(port1,120,true);
  assert.equal((await callKtor(port1,tokenDelta,'/inazuma/market/auctions/5')).body.state,'ACTIVE');
  await g.waitForFunction(() => window.__marketStore.tabMemory.MARKET.slots.find(s => s.id === '5').ad.state === 'ACTIVE',null,{timeout:5000});
  assert.ok(await alpha.page.evaluate(() => window.__marketStore.hasSellerTabDiode && !window.__realtimeStore.pendingOfflineNotices.length));
  assert.ok(await alpha.page.locator('[data-testid="tab-diode-MY_ADS"]').isVisible());
  // JOURNEY 1 (Y05 + Y06 + Y01): Cross-instance Auction Bid + Extension + Custom Input + Private Decision + Sale!
  // =========================================================================
  // Advance clock to +1750s (50s left on Auction 1 -> next bid extends endAt by +60s!)
  await advanceClock(port1, 1750, false);

  // Open Auction 1 on Alpha (Ktor #1) and Beta (Ktor #2); Delta stays on the Market grid!
  await alpha.page.locator('[data-ad-id="1"]').click();
  await alpha.page.locator('[data-testid="auction-detail-content"]').waitFor({ state: 'visible' });
  await beta.page.locator('[data-ad-id="1"]').click();
  await beta.page.locator('[data-testid="auction-detail-content"]').waitFor({ state: 'visible' });

  // Beta (Ktor #2) bids 30 golds -> Alpha (Ktor #1) sees 30 golds AUTOMATICALLY via PG LISTEN/NOTIFY!
  const relayControl = async action => {
    const response = await fetch('http://127.0.0.1:'+port1+'/test-control/'+action,{method:'POST'});
    assert.equal(response.status,200);
  };
  await relayControl('pause-relay');
  for (let i=0;i<80 && (await getMetrics(port1)).relayState!=='RECONNECTING';i++) await new Promise(resolve=>setTimeout(resolve,50));
  assert.equal((await getMetrics(port1)).relayState,'RECONNECTING');
  const tBid1Start = Date.now();
  await beta.page.locator('[data-testid="bid-amount-input"]').fill('30');
  await beta.page.locator('[data-testid="bid-submit-btn"]').click();
  await beta.page.waitForFunction(() => window.__marketStore.openDetail?.data?.currentPrice === '30');

  const price = alpha.page.getByTestId('detail-main-price');
  assert.equal((await price.innerText()).trim(),'10 golds');
  assert.equal((await getMetrics(port1)).price,'30');
  const relayReadStart = await alpha.page.evaluate(() => window.__httpCalls.length);
  await relayControl('resume-relay');
  await price.filter({hasText:'30'}).waitFor();
  assert.ok(sseAuditLog.some(e => e.session === 'Alpha-Ktor1' && e.payload?.reason === 'relay_reconnected'));
  assert.ok(await alpha.page.evaluate(n=>window.__httpCalls.slice(n).some(c=>c.endpoint.endsWith('/auctions/1') && c.status===200),relayReadStart));
  mark('Y03 SQL 30, DOM 10 before release, DOM 30 after resync');
  // Observe on Alpha (Ktor #1) WITHOUT ANY syncMarket()!
  await alpha.page.waitForFunction(() => window.__marketStore.openDetail?.data?.currentPrice === '30', null, { timeout: 8000 });
  const bid1Latency = Date.now() - tBid1Start;
  timeline.push({ step: 'Y05-bid1-cross-instance', from: 'Beta(Ktor2)', to: 'Alpha(Ktor1)', totalMs: bid1Latency });

  // Verify Delta's grid updated price in place to 30 WITHOUT reordering slots!
  await delta.page.waitForFunction(
    () => document.querySelector('[data-ad-id="1"] [data-testid="ad-price"]')?.textContent?.includes('30'),
    null,
    { timeout: 8000 },
  );

  await g.waitForFunction(() => document.querySelector('[data-ad-id="1"] [data-testid="ad-price"]')?.textContent.includes('30'));
  assert.equal(await fav.getAttribute('aria-pressed'), 'true');
  const priced = await position();
  console.log('GRID', JSON.stringify({initialGrid,priced}));
  assert.deepEqual(priced,initialGrid);
  async function balances(betaLocked,gammaLocked,fifthLocked) {
    for (const [token,gold,locked] of [[tokenBeta,8000,betaLocked],[tokenGamma,6000,gammaLocked],[tokenFifth,5000,fifthLocked]]) {
      const result = await callKtor(port1,token,'/inazuma/market/balance');
      assert.deepEqual([result.body.lockedGold,result.body.availableGold],[String(locked),String(gold-locked)]);
    }
  }
  await balances(55,0,0);
  // Gamma (HTTP on Ktor #1) outbids Beta at 35 golds (at t=+1770s -> 1st remote 60s extension to 18:00:30Z!)
  // Beta's bid input is STILL INTACT -> must auto-update to new minimum (37), release 30 golds, show "Enchère dépassée" toast, and hide anonymous Gamma!
  await advanceClock(port1, 1770, false);
  const opGamma1 = (await callKtor(port1, tokenGamma, '/inazuma/market/operations', { method: 'POST', body: '{}' })).body.operationId;
  const endBeforeExt1 = await beta.page.evaluate(() => window.__marketStore.openDetail?.data?.endAt);
  const tOutbid = Date.now();
  const bidGammaRes = await callKtor(port1, tokenGamma, '/inazuma/market/auctions/1/bids', {
    method: 'POST',
    body: JSON.stringify({ operationId: opGamma1, version: '2', amount: '35', anonymous: true }),
  });
  assert.equal(bidGammaRes.status, 200);
  await balances(25,35,0);

  await beta.page.waitForFunction(() => window.__marketStore.openDetail?.data?.currentPrice === '35', null, { timeout: 8000 });
  await beta.page.locator('[data-testid="market-toast-outbid"]').waitFor({ state: 'visible', timeout: 8000 });
  const outbidLatency = Date.now() - tOutbid;
  timeline.push({ step: 'Y05-outbid-extension1-toast', from: 'Gamma(Ktor1)', to: 'Beta(Ktor2)', totalMs: outbidLatency });

  const endAfterExt1 = await beta.page.evaluate(() => window.__marketStore.openDetail?.data?.endAt);
  assert.notEqual(endAfterExt1, endBeforeExt1, 'First 60s extension must update endAt');
  // Intact input auto-updated to minimum 37!
  assert.equal(await beta.page.locator('[data-testid="bid-amount-input"]').inputValue(), '37', 'Intact bid input must follow new minimum');
  await beta.page.waitForFunction(() => window.__marketStore.balance?.availableGold === '7975', null, { timeout: 8000 });
  const betaModalText = await beta.page.locator('[data-testid="auction-detail-content"]').textContent();
  assert.ok(!betaModalText.includes('Gamma'), 'Anonymous bidder Gamma must NEVER leak username');

  // Now Beta modifies input via + button (37 -> 38, marking it CUSTOM), then Epsilon bids 42 (2nd 60s extension at +1795s -> 18:00:55Z)!
  await beta.page.locator('[data-testid="bid-step-plus"]').click();
  assert.equal(await beta.page.locator('[data-testid="bid-amount-input"]').inputValue(), '38');

  const keyboard = await createRealSession('Keyboard', idBeta, tokenBeta, port2, '/inazuma/market');
  await keyboard.page.locator('[data-ad-id="1"]').click();
  const field = keyboard.page.locator('[data-testid="bid-amount-input"]');
  await field.fill('');
  await field.pressSequentially('39');
  await advanceClock(port1, 1795, false);
  const opFifth1 = (await callKtor(port1, tokenFifth, '/inazuma/market/operations', { method: 'POST', body: '{}' })).body.operationId;
  const bidFifthRes = await callKtor(port1, tokenFifth, '/inazuma/market/auctions/1/bids', {
    method: 'POST',
    body: JSON.stringify({ operationId: opFifth1, version: '3', amount: '42', anonymous: true }),
  });
  assert.equal(bidFifthRes.status, 200);
  await balances(25,0,42);

  // OBSERVE ON BETA (Ktor #2) WITHOUT FORCED SYNC:
  // Price updates to 42, endAt extends AGAIN (2nd extension!), custom input '38' is PRESERVED and submit is disabled!
  await beta.page.waitForFunction(() => window.__marketStore.openDetail?.data?.currentPrice === '42', null, { timeout: 8000 });
  await keyboard.page.waitForFunction(() => window.__marketStore.openDetail?.data?.currentPrice === '42');
  assert.equal(await field.inputValue(), '39');
  assert.ok(await keyboard.page.locator('[data-testid="bid-submit-btn"]').isDisabled());
  await snapshot('Keyboard', keyboard.page);
  assert.ok(!httpAudit.Keyboard.some(c => c.method === 'POST' && c.endpoint.endsWith('/bids')));
  await keyboard.ctx.close();
  const endAfterExt2 = await beta.page.evaluate(() => window.__marketStore.openDetail?.data?.endAt);
  assert.equal(Date.parse(endAfterExt1), Date.parse('2026-12-25T18:00:30Z'));
  assert.equal(Date.parse(endAfterExt2), Date.parse('2026-12-25T18:00:55Z'));
  assert.notEqual(endAfterExt2, endAfterExt1, 'Second 60s extension must update endAt');
  assert.equal(await beta.page.locator('[data-testid="bid-amount-input"]').inputValue(), '38', 'Custom input must be preserved after remote outbid');
  assert.equal(await beta.page.locator('[data-testid="bid-submit-btn"]').isDisabled(), true, 'Submit must be disabled when custom amount < new minimum');

  await captureDesktopAndMobile(beta.page, 'R01-auction-outbid-custom-preserved', {
    test: 'Y05',
    account: 'Beta (Ktor #2)',
    phase: 'Après surenchère distante anonyme + 2 prolongations + saisie personnalisée 38 conservée + avis dépassée',
  });

  // Gamma was outbid while absent. Viewing the grid alone must not clear the event.
  const devices = [];
  for (const [label,port] of [['Gamma1',port1],['Gamma2',port2]]) {
    const device = await createRealSession(label,idGamma,tokenGamma,port,'/inazuma/market');
    devices.push(device);
    await device.page.locator('[data-ad-id="1"]').waitFor({state:'visible'});
    await device.page.waitForFunction(() => window.__marketStore.unreadParticipantAdIds.has('1'));
    assert.equal(await device.page.evaluate(() => window.__realtimeStore.pendingOfflineNotices.length),0);
    assert.ok(await device.page.locator('[data-testid="tab-diode-MY_OFFERS"]').isVisible());
  }
  await devices[0].page.locator('[data-ad-id="1"]').click();
  await devices[0].page.locator('[data-testid="auction-detail-content"]').waitFor({state:'visible'});
  await devices[0].page.waitForFunction(() => !window.__marketStore.unreadParticipantAdIds.has('1'));
  assert.ok(await devices[1].page.evaluate(() => window.__marketStore.unreadParticipantAdIds.has('1')));
  for (const [i,device] of devices.entries()) {
    await snapshot('Gamma'+(i+1),device.page);
    await device.ctx.close();
  }
  // Beta now bids 50 golds (takes lead under reserve=100)!
  await beta.page.locator('[data-testid="bid-amount-input"]').fill('50');
  await beta.page.locator('[data-testid="bid-submit-btn"]').click();
  await beta.page.waitForFunction(() => window.__marketStore.openDetail?.data?.currentPrice === '50', null, { timeout: 8000 });

  // Auction 4 settles live. Auction 1 enters private decision.
  const tDecision = Date.now();
  await advanceClock(port1, 1860, true);

  // OBSERVE WITHOUT FORCED SYNC:
  // - Alpha (Ktor #1) & Beta (Ktor #2) stay open on Auction 1 in AWAITING_DECISION + receive decision toast!
  // - Delta (Unauthorized on Ktor #2) sees Auction 1 immediately PURGED to neutral slot!
  await alpha.page.waitForFunction(() => window.__marketStore.openDetail?.data?.state === 'AWAITING_DECISION', null, { timeout: 8000 });
  await beta.page.waitForFunction(() => window.__marketStore.openDetail?.data?.state === 'AWAITING_DECISION', null, { timeout: 8000 });
  await delta.page.locator('[data-neutral-ad-id="1"]').waitFor({ state: 'visible', timeout: 8000 });
  timeline.push({ step: 'Y06-private-decision-and-delta-purge', ms: Date.now() - tDecision });

  await captureDesktopAndMobile(alpha.page, 'R02-auction-decision-seller', {
    test: 'Y06',
    account: 'Alpha (Ktor #1)',
    phase: 'Décision vendeur sous réserve atteinte en temps réel',
  });

  // Alpha accepts Auction 1 sale (Ktor #1) -> Beta (Ktor #2) closes detail & receives live "Enchère remportée" toast + auto-ack!
  await g.locator('[data-neutral-ad-id="1"]').waitFor({state:'visible'});
  await g.waitForFunction(() => !window.__marketStore.tabMemory.FAVORITES.slots.some(s => s.id === '1' && s.kind === 'ad'));
  const privateGrid = await position();
  writeFileSync(resolve(visualDir,'grid.json'), JSON.stringify({initialGrid,priced,privateGrid}));
  assert.deepEqual(privateGrid, initialGrid);
  await snapshot('Grid',g);
  await grid.ctx.close();
  const collection = await createRealSession('Collection', idAlpha, tokenAlpha, port2, '/inazuma/collection/me');
  const editor = await createRealSession('Editor', idAlpha, tokenAlpha, port2, '/inazuma/home'); await editor.page.evaluate(() => window.__router.push('/inazuma/teambuilder/6'));
  const title = editor.page.locator('input').first();
  await title.fill('Alpha local');
  const owned = collection.page.locator('.player-grid .owned');
  await collection.page.waitForFunction(() => document.querySelectorAll('.player-grid .owned').length === 4);
  console.log('A09 initial', await owned.count());
  assert.equal(await owned.count(), 4);
  const clients = [collection, editor];
  for (const {page} of clients) {
    await page.evaluate(() => window.__cut());
    await page.waitForFunction(() => window.__realtimeStore.status !== 'connected');
  }
  await collection.page.screenshot({path: resolve(visualDir, 'A09-initial.png')});
  assert.equal((await getMetrics(port2)).relayState, 'CONNECTED');
  assert.equal(await collection.page.evaluate(() => window.__marketStore.balance.gold), '5025');
  mark('A09 accept click');
  const tAccept = Date.now();
  await alpha.page.locator('[data-testid="seller-accept-btn"]').click();
  await beta.page.locator('[data-testid="market-toast-auction_won"]').waitFor({ state: 'visible', timeout: 8000 });
  await beta.page.waitForFunction(() => window.__marketStore.openDetail === null, null, { timeout: 8000 });
  timeline.push({ step: 'Y06-auction-won-live-toast', from: 'Alpha(Ktor1)', to: 'Beta(Ktor2)', ms: Date.now() - tAccept });

  mark('A09 Beta detail closed after sale');
  assert.equal((await getMetrics(port2)).relayReconnects, 0);
  assert.equal(await owned.count(), 4);
  for (const {page} of clients) {
    await page.evaluate(() => window.__resume());
    await page.waitForFunction(() => window.__realtimeStore.status === 'connected');
  }
  try {
    await collection.page.waitForFunction(() => document.querySelectorAll('.player-grid .owned').length === 3, null, {timeout: 5000});
    await editor.page.getByText(/exemplaire placé/).waitFor({timeout: 5000});
    assert.equal(await title.inputValue(), 'Alpha local');
    await collection.page.waitForFunction(() => window.__marketStore.balance?.gold === '5075', null, {timeout: 5000});
  } finally {
    console.log('A09 final', await owned.count(), await title.inputValue(), await collection.page.evaluate(() => window.__marketStore.balance?.gold));
    for (const [i,{page}] of clients.entries()) await page.screenshot({path: resolve(visualDir, 'A09-final-'+i+'.png')});
  }
  mark('A09 DOM and balance observed');
  for (const [i,{ctx,page}] of clients.entries()) {
    assert.equal(await page.evaluate(() => window.__realtimeStore.activeStreamCount), 1);
    await snapshot(i ? 'Editor' : 'Collection', page);
    await ctx.close();
  }
  // Wait for Beta's live toast ack POST /notices/ack to complete
  await beta.page.waitForFunction(
    () => window.__httpCalls.some((c) => c.endpoint === '/inazuma/market/notices/ack' && c.status === 200),
    null,
    { timeout: 8000 },
  );

  // Verify Delta received ZERO frames mentioning ad 1 AFTER ad 1 entered AWAITING_DECISION!
  const deltaPrivateLeaks = sseAuditLog.filter(
    (e) => e.session === 'Delta-Ktor2' && e.payload?.adId === '1' && e.payload?.state === 'AWAITING_DECISION',
  );
  assert.equal(deltaPrivateLeaks.length, 0, 'Delta must NEVER receive AWAITING_DECISION state for private ad 1');

  // =========================================================================
  // The seller observes real mutations on node 1 while subscribed on node 2.
  const seller = await createRealSession('Seller', idAlpha, tokenAlpha, port2, '/inazuma/market');
  await seller.page.locator('[data-ad-id="3"]').click();
  const trade = (id, token) => callKtor(port1, token, '/inazuma/market/trades/' + id);
  const mutate = async (id, token, path, body) => {
    const operationId = (await callKtor(port1, token, '/inazuma/market/operations', {method:'POST', body:'{}'})).body.operationId;
    mark('trade ' + id + path + ' action');
    const response = await callKtor(port1, token, '/inazuma/market/trades/' + id + path, {
      method: 'POST', body: JSON.stringify({operationId, ...body}),
    });
    assert.equal(response.status, 200, JSON.stringify(response.body));
    mark('trade ' + id + path + ' response');
  };
  const waitTrade = version => seller.page.waitForFunction(v =>
    window.__marketStore.openDetail?.data?.version === v, version, {timeout: 5000});
  await waitTrade('2');
  await mutate(3, tokenGamma, '/offers', {version:'2', cards:['31']});
  await waitTrade('3');
  const gamma = await seller.page.evaluate(() => window.__marketStore.openDetail.data.offers.find(o => o.username === 'Gamma'));
  assert.equal(gamma.state, 'PENDING');
  const path = '/offers/' + gamma.id;
  await mutate(3, tokenGamma, path + '/edit', {version:'3', offerVersion:'1', cards:['32']});
  await waitTrade('4');
  assert.equal(await seller.page.evaluate(id => window.__marketStore.openDetail.data.offers.find(o => o.id === id).version, gamma.id), '2');
  await mutate(3, tokenAlpha, path + '/validate', {version:'4', offerVersion:'2'});
  await waitTrade('5');
  await seller.page.locator(`[data-testid="trade-offer-preview-${gamma.id}"]`).hover({timeout:4000});
  await seller.page.locator(`[data-testid="offer-action-accept-${gamma.id}"]`).click();
  const comparison = seller.page.locator('[data-testid="trade-lot-comparison"]');
  await comparison.waitFor({state:'visible'});
  await mutate(3, tokenGamma, path + '/withdraw', {version:'5', offerVersion:'3'});
  await comparison.waitFor({state:'detached',timeout:5000});
  await waitTrade('6');
  assert.equal(await seller.page.evaluate(() => window.__marketStore.openDetail.data.offers.length), 1);
  // A second offer disappears silently when its author publishes its card.
  await mutate(3, tokenDelta, '/offers', {version:'6',cards:['41']});
  await waitTrade('7');
  const beforeRemoval = sseAuditLog.length;
  const tradeOp = (await callKtor(port1,tokenDelta,'/inazuma/market/operations',{method:'POST',body:'{}'})).body.operationId;
  const publishTrade = await callKtor(port1,tokenDelta,'/inazuma/market/trades',{method:'POST',
    body:JSON.stringify({operationId:tradeOp, cards:['41'],durationMinutes:30,anonymous:false,wishes:[]})});
  assert.equal(publishTrade.status,200,publishTrade.raw);
  await waitTrade('8');
  assert.equal(await seller.page.evaluate(() => window.__marketStore.openDetail.data.offers.length),1);
  assert.ok(!sseAuditLog.slice(beforeRemoval).some(e => ['Seller','Delta-Ktor2'].includes(e.session) && e.payload?.type === 'toast' && e.payload.adId === '3'));
  // An absent participant on the cancelled trade must not get a durable notice.
  await mutate(3, tokenFifth, '/offers', {version:'8',cards:['51']});
  await waitTrade('9');
  // Another trade will lose both validated offers before its decision deadline.
  for (const [actor,card] of [[tokenAlpha,'119'],[tokenGamma,'35']]) {
    const current = (await trade(58,actor)).body;
    await mutate(58,actor,'/offers',{version:current.version,cards:[card]});
    const mine = (await trade(58,actor)).body.offers.find(o => o.isMine);
    const latest = (await trade(58,tokenDelta)).body;
    await mutate(58,tokenDelta,'/offers/'+mine.id+'/validate',{version:latest.version,offerVersion:mine.version});
  }
  await snapshot('Seller', seller.page);
  assert.ok(!httpAudit.Seller.some(c => c.method === 'POST' && c.endpoint.endsWith('/accept')));
  await seller.ctx.close();

  // JOURNEY 2 (Y07 + Y08 + Y09 + Y11): Trade Edit Interrupted + Off-Market Toast on Collection & LineupEditor + Private Decision!
  // =========================================================================
  await alpha.page.locator('[data-ad-id="2"]').click();
  await alpha.page.locator('[data-testid="trade-detail-content"]').waitFor({ state: 'visible' });
  await beta.page.locator('[data-ad-id="2"]').click();
  await beta.page.locator('[data-testid="trade-detail-content"]').waitFor({ state: 'visible' });

  // Beta opens EDIT on their PENDING offer on Trade 2 (opens right-side editor!)
  const betaOfferId = await beta.page.evaluate(() =>
    window.__marketStore.openDetail?.data?.offers?.find((o) => o.isMine && o.state === 'PENDING')?.id,
  );
  assert.ok(betaOfferId, 'Beta PENDING offer must exist on Trade 2');
  await beta.page.locator(`[data-testid="trade-offer-preview-${betaOfferId}"]`).hover();
  await beta.page.locator(`[data-testid="offer-action-edit-${betaOfferId}"]`).click();
  await beta.page.locator('[data-testid="trade-offer-editor"]').waitFor({ state: 'visible' });

  // Meanwhile Alpha (Ktor #1) clicks VALIDATE on Beta's PENDING offer!
  const tValidate = Date.now();
  await alpha.page.locator('[data-testid="trade-section-toggle-PENDING"]').click();
  await alpha.page.locator(`[data-testid="trade-offer-preview-${betaOfferId}"]`).hover();
  await alpha.page.locator(`[data-testid="offer-action-validate-${betaOfferId}"]`).click();

  // OBSERVE ON BETA (Ktor #2) WITHOUT FORCED SYNC:
  // Editor closes immediately + explanatory concurrency modal appears + "Offre validée" toast appears!
  await beta.page.locator('[data-testid="trade-concurrency-message"]').waitFor({ state: 'visible', timeout: 8000 });
  await beta.page.locator('[data-testid="market-toast-offer_validated"]').waitFor({ state: 'visible', timeout: 8000 });
  timeline.push({ step: 'Y08-trade-edit-interrupted-cross-instance', ms: Date.now() - tValidate });

  await captureDesktopAndMobile(beta.page, 'R03-trade-edit-interrupted-realtime', {
    test: 'Y08',
    account: 'Beta (Ktor #2)',
    phase: 'Édition d’offre interrompue par validation vendeur distante + modale explicative + avis',
  });

  await beta.page.locator('[data-testid="confirm-dialog-confirm"]').click();
  await beta.page.locator('[data-testid="close-detail"]').click();

  // Y01 + Y11: Beta navigates to Collection and LineupEditor -> SAME single SSE connection (connectCount === 1)!
  const connectCountBeforeNav = await beta.page.evaluate(() => window.__realtimeStore.connectCount);
  assert.equal(connectCountBeforeNav, 1, 'Must keep single SSE connection before route change');

  await beta.page.evaluate(() => window.__router.push('/inazuma/collection/me'));
  await beta.page.waitForFunction(() => window.__router.currentRoute.value.name === 'InazumaMyCollection');
  await beta.page.waitForTimeout(200);
  assert.equal(await beta.page.evaluate(() => window.__realtimeStore.connectCount), 1, 'No new SSE stream on Collection');

  await beta.page.evaluate(() => window.__router.push('/inazuma/teambuilder/5'));
  await beta.page.waitForFunction(() => window.__router.currentRoute.value.name === 'InazumaLineupEditor');
  const titleInput = beta.page.locator('input').first();
  await titleInput.waitFor({ state: 'visible', timeout: 8000 });
  assert.equal(await beta.page.evaluate(() => window.__realtimeStore.connectCount), 1, 'No new SSE stream on LineupEditor');

  // Make an unsaved edit in LineupEditor (change title) to verify realtime events NEVER wipe dirty edits!
  await titleInput.fill('Equipe Beta Modifiee');

  const betaCollection = await createRealSession('BetaCollection',idBeta,tokenBeta,port2,'/inazuma/collection/me');
  await betaCollection.page.locator('.player-grid .owned').first().waitFor({state:'visible'});
  // Alpha (Ktor #1) cancels Trade 3 (where Beta has a PENDING offer!) -> Beta sees "Annonce annulée" toast ON LineupEditor!
  const pending3 = (await trade(3,tokenAlpha)).body.offers.find(o=>o.username==='Beta');
  await mutate(3,tokenAlpha,'/offers/'+pending3.id+'/validate',{version:'9',offerVersion:pending3.version});
  await beta.page.getByTestId('market-toast-offer_validated').filter({ hasText: '#3' }).waitFor();
  await alpha.page.locator('[data-testid="close-detail"]').click();
  const opCancel3 = (await callKtor(port1, tokenAlpha, '/inazuma/market/operations', { method: 'POST', body: '{}' })).body.operationId;
  const tCancel3 = Date.now();
  const cancelRes = await callKtor(port1, tokenAlpha, '/inazuma/market/trades/3/cancel', {
    method: 'POST',
    body: JSON.stringify({ operationId: opCancel3, version: '10' }),
  });
  assert.equal(cancelRes.status, 200);
  assert.equal((await callKtor(port1,tokenFifth,'/inazuma/market/notices')).body.notices.length,0);

  await beta.page.locator('[data-testid="market-toast-cancelled"]').waitFor({ state: 'visible', timeout: 8000 });
  await betaCollection.page.locator('[data-testid="market-toast-cancelled"]').waitFor({state:'visible'});
  await snapshot('BetaCollection',betaCollection.page);
  await betaCollection.ctx.close();
  timeline.push({ step: 'Y11-cancel-toast-on-lineup-editor', ms: Date.now() - tCancel3 });
  // Confirm dirty title edit in LineupEditor was PRESERVED!
  if (await titleInput.isVisible()) {
    assert.equal(await titleInput.inputValue(), 'Equipe Beta Modifiee', 'LineupEditor unsaved edits must survive realtime updates');
  }

  await captureDesktopAndMobile(beta.page, 'R04-toast-on-lineup-editor', {
    test: 'Y11',
    account: 'Beta (Ktor #2)',
    phase: 'Avis d’annulation volontaire reçu sur LineupEditor sans changement de page ni perte de saisie',
  });

  // Navigate back to Market on Beta (confirming leave dialog automatically if prompted)
  beta.page.once('dialog', (d) => d.accept());
  await beta.page.evaluate(() => window.__router.push('/inazuma/market'));
  await beta.page.waitForFunction(() => window.__router.currentRoute.value.name === 'InazumaMarket');

  await mutate(2, tokenFifth, '/offers', {version:'5', cards:['50']});
  assert.ok((await trade(2,tokenAlpha)).body.offers.some(o => o.state === 'PENDING'));
  // Y09: Advance clock to +3600s + sweep -> Trade 2 (2 validated: Beta + Gamma) enters AWAITING_DECISION!
  await advanceClock(port1, 3600, true);
  // Delta loses access to Trade 2 immediately!
  await delta.page.locator('[data-neutral-ad-id="2"]').waitFor({ state: 'visible', timeout: 8000 });

  // Alpha rejects Gamma's validated offer on Trade 2 (2 -> 1 stays in AWAITING_DECISION!)
  const trade2Detail = (await callKtor(port1, tokenAlpha, '/inazuma/market/trades/2')).body;
  assert.equal(trade2Detail.state, 'AWAITING_DECISION');
  assert.equal(trade2Detail.offers.filter(o => o.state === 'VALIDATED').length, 2);
  assert.ok(!trade2Detail.offers.some(o => o.state === 'PENDING'));
  assert.equal((await trade(2,tokenFifth)).status,404);
  assert.equal((await trade(2,tokenBeta)).status,200);
  const gammaOffer = trade2Detail.offers.find((o) => !o.isMine && o.username === 'Gamma');
  assert.ok(gammaOffer, 'Gamma validated offer must exist');
  const opRejGamma = (await callKtor(port1, tokenAlpha, '/inazuma/market/operations', { method: 'POST', body: '{}' })).body.operationId;
  const rejRes = await callKtor(port1, tokenAlpha, `/inazuma/market/trades/2/offers/${gammaOffer.id}/reject`, {
    method: 'POST',
    body: JSON.stringify({ operationId: opRejGamma, version: trade2Detail.version, offerVersion: gammaOffer.version }),
  });
  assert.equal(rejRes.status, 200);
  // Trade 2 STILL exists in AWAITING_DECISION (2 -> 1 waits for decision_at!)
  assert.equal((await callKtor(port1, tokenAlpha, '/inazuma/market/trades/2')).status, 200);

  // =========================================================================
  const single = (await trade(2,tokenAlpha)).body;
  assert.equal(single.state, 'AWAITING_DECISION');
  assert.equal(single.offers.filter(o => o.state === 'VALIDATED').length,1);
  assert.equal((await trade(2,tokenGamma)).status,404);
  // JOURNEY 3 (Y12 + Y13): Offline Result (Trade 2 auto-accept at decision_at) + Home Diode + Recap + Cross-Device Ack!
  // =========================================================================
  // Close Beta-1 completely so Beta is 100% OFFLINE when Trade 2 auto-accepts at decision_at (+7200s)!
  await snapshot('Beta', beta.page);
  await beta.ctx.close();

  await advanceClock(port1,3660,true);
  for (const [actor,count] of [[tokenAlpha,2],[tokenGamma,1]]) {
    const state = (await trade(58,actor)).body;
    assert.equal(state.state,'AWAITING_DECISION');
    assert.equal(state.offers.filter(o => o.state === 'VALIDATED').length,count);
    const own = state.offers.find(o => o.isMine);
    await mutate(58,actor,'/offers/'+own.id+'/withdraw',{version:state.version,offerVersion:own.version});
    assert.equal((await trade(58,actor)).status,404);
  }
  assert.equal((await trade(58,tokenDelta)).status,404);
  // Advance clock to +7200s + sweep -> Trade 2 auto-accepts Beta's sole remaining validated offer AND deletes ad 2!
  await advanceClock(port1, 7200, true);
  assert.equal((await callKtor(port1, tokenBeta, '/inazuma/market/trades/2')).status, 404);

  // Now open TWO independent Chrome sessions for Beta (Device 1 on Ktor #2, Device 2 on Ktor #1) on /inazuma/home!
  const betaDev1 = await createRealSession('BetaDev1-Ktor2', idBeta, tokenBeta, port2, '/inazuma/home');
  const betaDev2 = await createRealSession('BetaDev2-Ktor1', idBeta, tokenBeta, port1, '/inazuma/home');

  // On Home: BOTH devices see the Home Market diode LIT, and NEITHER opens a recap modal on Home!
  await betaDev1.page.locator('[data-testid="home-market-diode"]').waitFor({ state: 'visible', timeout: 8000 });
  await betaDev2.page.locator('[data-testid="home-market-diode"]').waitFor({ state: 'visible', timeout: 8000 });
  assert.equal(await betaDev1.page.locator('[data-testid="market-recap-dialog"]').count(), 0, 'No recap auto-open on Home');
  assert.equal(await betaDev2.page.locator('[data-testid="market-recap-dialog"]').count(), 0, 'No recap auto-open on Home');

  await captureDesktopAndMobile(betaDev1.page, 'R05-home-diode-offline-notice', {
    test: 'Y12',
    account: 'Beta Device 1 (Ktor #2)',
    phase: 'Accueil avec diode Marché allumée pour résultat hors ligne (aucun récapitulatif sur l’accueil)',
  });

  // Device 1 clicks Marché -> Recap opens ONCE with Trade 2 completed outcome, and acks ONLY presented ID!
  await betaDev1.page.evaluate(() => { window.__loseAck = true; });
  mark('Y13 open');
  const tRecapOpen = Date.now();
  // Controlled visibility simulation in real Chrome, real HTTP/SSE and SQL.
  await betaDev1.page.evaluate(() => {
    Object.defineProperty(document, 'visibilityState', {value:'hidden', configurable:true});
    document.dispatchEvent(new Event('visibilitychange'));
  });
  await betaDev1.page.locator('[data-testid="home-market-button"]').click();
  await betaDev1.page.waitForFunction(() => window.__realtimeStore.inMarket && window.__realtimeStore.pendingOfflineNotices.length > 0);
  assert.deepEqual(await betaDev1.page.evaluate(() => [document.visibilityState, window.__realtimeStore.recapOpen,
    window.__httpCalls.filter(c => c.endpoint.endsWith('/notices/ack')).length]), ['hidden',false,0]);
  const stock = (await getMetrics(port1)).betaPending;
  assert.ok(stock > 0);
  mark('Y12 hidden SQL rows ' + stock);
  async function measureRecap(page, count) {
    await page.evaluate(() => {
      window.__recapStart = Date.now();
      window.__callStart = window.__httpCalls.length;
    });
    return async () => {
      const result = await page.evaluate(() => ({
        elapsedMs: Date.now() - window.__recapStart,
        rows: document.querySelectorAll('[data-recap-notice-id]').length,
        calls: window.__httpCalls.slice(window.__callStart).filter(c => c.endpoint.includes('/notices')),
      }));
      assert.equal(result.rows, count);
      writeFileSync(resolve(visualDir, 'cost-' + count + '.json'), JSON.stringify(result));
    };
  }
  const ordinaryCost = await measureRecap(betaDev1.page, stock);
  await betaDev1.page.evaluate(() => {
    delete document.visibilityState;
    document.dispatchEvent(new Event('visibilitychange'));
  });
  await betaDev1.page.locator('[data-testid="market-recap-dialog"]').waitFor({ state: 'visible', timeout: 8000 });
  await ordinaryCost();
  mark('Y13 dialog observed');
  await betaDev1.page.waitForFunction(() => window.__lostAfterSuccess === true);
  assert.equal((await getMetrics(port1)).betaPending,0);
  mark('Y13 successful ACK response discarded');
  const recapText = await betaDev1.page.locator('[data-testid="market-recap-dialog"]').textContent();
  assert.ok(recapText.includes('Échange réalisé'), 'Recap must display offline trade completed outcome');
  assert.ok(recapText.includes('Tornade de Feu'), 'Recap must identify card model autonomously after ad deletion');

  await captureDesktopAndMobile(betaDev1.page, 'R06-market-recap-offline', {
    test: 'Y12',
    account: 'Beta Device 1 (Ktor #2)',
    phase: 'Récapitulatif temporaire unique à la première ouverture du Marché après suppression d’annonce',
  });

  // Verify recap stayed open for user reading despite own ack echo, then dismiss cleanly!
  assert.equal(await betaDev1.page.locator('[data-testid="market-recap-dialog"]').isVisible(), true, 'Recap must remain visible until user closes it');
  await betaDev1.page.locator('[data-testid="confirm-dialog-confirm"]').click();
  await betaDev1.page.locator('[data-testid="market-recap-dialog"]').waitFor({ state: 'hidden' });

  // OBSERVE ON BETA DEVICE 2 (Ktor #1) WITHOUT ANY FORCED SYNC:
  // Cross-instance PG LISTEN/NOTIFY propagates ack -> Beta Device 2's Home diode turns OFF automatically!
  await betaDev2.page.locator('[data-testid="home-market-diode"]').waitFor({ state: 'hidden', timeout: 8000 });
  mark('Y13 second device diode off');
  timeline.push({ step: 'Y13-cross-device-ack-home-diode-off', from: 'BetaDev1(Ktor2)', to: 'BetaDev2(Ktor1)', ms: Date.now() - tRecapOpen });

  // When Device 2 now opens Market -> NO recap dialog appears (already acknowledged)!
  await betaDev2.page.locator('[data-testid="home-market-button"]').click();
  await betaDev2.page.waitForFunction(() => window.__router.currentRoute.value.name === 'InazumaMarket');
  await betaDev2.page.waitForTimeout(400);
  assert.equal(await betaDev2.page.locator('[data-testid="market-recap-dialog"]').count(), 0, 'Already-acked notice must NOT reappear on Device 2');

  // =========================================================================
  // JOURNEY 4 (Y04): Stable Grid check on Delta (discreet pending-refresh banner preserved, neutral slots intact)
  // =========================================================================
  await delta.page.locator('[data-testid="market-pending-refresh"]').waitFor({ state: 'visible', timeout: 5000 });
  await captureDesktopAndMobile(delta.page, 'R07-grid-stable-neutral-banner', {
    test: 'Y04',
    account: 'Delta (Ktor #2)',
    phase: 'Grille stable avec emplacements neutres après disparition et bandeau discret d’actualisation',
  });

  const idleStart = Date.now();
  const calls = () => delta.page.evaluate(() => window.__httpCalls.length);
  const initialCalls = await calls();
  await delta.page.waitForTimeout(5500);
  const idle = {session: 'Delta-Ktor2', from: idleStart, to: Date.now(), requests: await calls() - initialCalls};
  assert.equal(idle.requests, 0);
  for (const [name,client] of Object.entries({alpha,delta,betaDev1,betaDev2})) await snapshot(name,client.page);
  // Propagation measurements are over. Exercise the explicit refresh independently.
  await delta.page.locator('[data-testid="market-pending-refresh"] button').click();
  await delta.page.locator('[data-testid="market-pending-refresh"]').waitFor({state:'hidden',timeout:5000});
  assert.equal(await delta.page.locator('[data-neutral-ad-id]').count(),0);
  await delta.page.locator('[data-ad-id="5"]').waitFor({state:'visible', timeout:5000});
  // The cross-device check is complete. Only one bidder session remains for the live result.
  await betaDev2.ctx.close();
  // Y06 + Y12/13. A seller rejects a live bid while two separate auctions end offline.
  const auction = async (token, path, body) => {
    const operationId = (await callKtor(port1,token,'/inazuma/market/operations',{method:'POST',body:'{}'})).body.operationId;
    mark('auction ' + path + ' action');
    const result = await callKtor(port1,token,'/inazuma/market/auctions'+path,{
      method:'POST',body:JSON.stringify({operationId,...body}),
    });
    assert.equal(result.status,200,result.raw);
    mark('auction ' + path + ' response');
  };
  for (const [token,card] of [[tokenAlpha,'117'],[tokenGamma,'33'],[tokenGamma,'34']]) {
    await auction(token,'',{cards:[card],durationMinutes:30,anonymous:false,startingPrice:'10',reservePrice:'100',autoReject:false});
  }
  await auction(tokenBeta,'/59/bids',{version:'1',amount:'30',anonymous:false});
  await betaDev1.page.waitForFunction(() => window.__marketStore.balance?.lockedGold === '30');
  await advanceClock(port1,9000,true);
  const decision = (await callKtor(port1,tokenAlpha,'/inazuma/market/auctions/59')).body;
  assert.equal(decision.state,'AWAITING_DECISION');
  await auction(tokenAlpha,'/59/reject',{version:decision.version});
  for (const [page,text] of [[alpha.page,'Enchère non vendue'],[betaDev1.page,'Vente non réalisée']]) {
    const toast = page.locator('[data-testid="market-toast-auction_unsold"]');
    await toast.waitFor({state:'visible', timeout:5000});
    assert.ok((await toast.textContent()).includes(text));
  }
  await betaDev1.page.waitForFunction(() => window.__marketStore.balance?.lockedGold === '0' && window.__marketStore.balance.availableGold === '7925');
  assert.equal((await callKtor(port1,tokenBeta,'/inazuma/market/auctions/59')).status,404);
  await betaDev1.page.evaluate(() => window.__cut());
  await betaDev1.page.waitForFunction(() => window.__realtimeStore.status !== 'connected');
  await betaDev1.page.evaluate(() => window.__resume());
  await betaDev1.page.waitForFunction(() => window.__realtimeStore.status === 'connected');
  assert.equal((await callKtor(port1,tokenBeta,'/inazuma/market/notices')).body.notices.length,0);
  assert.equal(await betaDev1.page.locator('[data-testid="market-recap-dialog"]').count(),0);
  assert.ok(await betaDev1.page.locator('[data-testid="market-toast-auction_unsold"]').count() <= 1);

  const twins = [];
  for (const [name,port] of [['Twin1',port1],['Twin2',port2]]) {
    const client = await createRealSession(name,idGamma,tokenGamma,port,'/inazuma/home');
    twins.push(client);
    await client.page.waitForFunction(() => window.__realtimeStore.pendingOfflineNotices.length === 2);
    await client.page.evaluate(() => {
      window.__ackBarrier = new Promise(resolve => { window.__release = resolve; });
    });
  }
  await Promise.all(twins.map(({page}) => page.locator('[data-testid="home-market-button"]').click()));
  const presented = [];
  for (const {page} of twins) {
    await page.waitForFunction(() => window.__submitted?.length === 2);
    const ids = await page.locator('[data-recap-notice-id]').evaluateAll(nodes => nodes.map(n => n.dataset.recapNoticeId));
    assert.deepEqual(await page.evaluate(() => window.__submitted), ids);
    presented.push(ids);
  }
  assert.deepEqual(presented[0],presented[1]);
  assert.equal((await callKtor(port1,tokenGamma,'/inazuma/market/notices')).body.notices.length,2);
  mark('Y13 two dialogs with same two rows before ACK');
  await Promise.all(twins.map(({page}) => page.evaluate(() => window.__release())));
  for (const [i,{page,ctx}] of twins.entries()) {
    await page.waitForFunction(() => window.__httpCalls.some(c => c.endpoint.endsWith('/notices/ack') && c.status === 200));
    await snapshot('Twin'+(i+1),page);
    await ctx.close();
  }
  assert.equal((await callKtor(port1,tokenGamma,'/inazuma/market/notices')).body.notices.length,0);
  mark('Y13 both ACK complete');
  async function publishCopy(token, card, durationMinutes=30) {
    const operation = await callKtor(port1, token, '/inazuma/market/operations', {method:'POST', body:'{}'});
    const response = await callKtor(port1, token, '/inazuma/market/trades', {
      method:'POST', body:JSON.stringify({operationId:operation.body.operationId, cards:[card], durationMinutes, wishes:[], anonymous:false}),
    });
    assert.equal(response.status, 200, response.raw);
    const sql = await getMetrics(port2);
    assert.equal(sql.latestLockedCopy, card);
    assert.equal(sql.relayState, 'CONNECTED');
    return sql.latestAd;
  }
  const lifecycle = await createRealSession('Layout',idDelta,tokenDelta,port2,'/inazuma/home');
  for (let cycle=0;cycle<2;cycle++) {
    await lifecycle.page.evaluate(()=>window.__router.push('/outside'));
    await lifecycle.page.waitForFunction(()=>window.__realtimeStore.activeStreamCount===0);
    await lifecycle.page.evaluate(()=>window.__router.push('/inazuma/home'));
    await lifecycle.page.waitForFunction(()=>window.__realtimeStore.status==='connected' && window.__realtimeStore.activeStreamCount===1);
    await lifecycle.page.waitForFunction(()=>window.__marketStore.balance?.gold==='4000');
    const startCalls = await lifecycle.page.evaluate(()=>window.__httpCalls.length);
    const count = await lifecycle.page.evaluate(()=>window.__realtimeStore.connectCount);
    await lifecycle.page.evaluate(()=>window.__cut());
    await lifecycle.page.waitForFunction(()=>window.__realtimeStore.status!=='connected');
    await lifecycle.page.evaluate(()=>{window.__resume(); document.dispatchEvent(new Event('visibilitychange'));});
    await lifecycle.page.waitForFunction(()=>window.__realtimeStore.status==='connected');
    assert.equal(await lifecycle.page.evaluate(()=>window.__realtimeStore.activeStreamCount),1);
    assert.ok(await lifecycle.page.evaluate(n=>window.__realtimeStore.connectCount<=n+2,count));
    await lifecycle.page.waitForFunction(n=>window.__httpCalls.slice(n).some(c=>c.endpoint.endsWith('/balance')),startCalls);
    const reads=await lifecycle.page.evaluate(n=>window.__httpCalls.slice(n).filter(c=>c.endpoint.endsWith('/balance')).length,startCalls);
    assert.equal(reads,1);
    mark('Y15 cycle '+cycle+' one balance read');
  }
  await lifecycle.page.evaluate(()=>window.__router.push('/outside'));
  await lifecycle.page.waitForFunction(()=>window.__realtimeStore.activeStreamCount===0);
  await snapshot('Layout',lifecycle.page);
  await lifecycle.ctx.close();
  const remote = await createRealSession('OtherBeta',idBeta,tokenBeta,port1,'/inazuma/home');
  const target = await publishCopy(tokenDelta, '49');
  assert.equal(target,'62');
  const results = [];
  for (const kind of ['offer', 'publication']) {
    const {ctx,page} = await createRealSession('A09b-'+kind,idBeta,tokenBeta,port2);
    const offer = kind === 'offer';
    if (offer) {
      await page.locator('[data-ad-id="'+target+'"]').click();
      await page.getByTestId('trade-offer-toggle-btn').click();
      await page.getByTestId('offer-add-card-btn').click();
    } else {
      await page.getByTestId('tab-PUBLISH').click();
      await page.getByRole('button',{name:'Échange',exact:true}).click();
      await page.getByLabel('Publier anonymement').check();
      await page.getByLabel(/Durée/).fill('00:45');
      await page.getByRole('button',{name:/＋ Carte/}).click();
    }
    await page.locator('dialog[open] img').last().click();
    const row = page.locator('dialog[open] tbody tr:not([aria-disabled="true"])').last();
    await row.click();
    await page.getByRole('button',{name:/Terminer/}).click();
    const attr = offer ? 'data-selected-offer-card-id' : 'data-selected-card-id';
    const selected = page.locator('['+attr+']');
    const card = await selected.getAttribute(attr);
    const submit = offer ? page.getByTestId('offer-submit-btn') : page.getByRole('button',{name:'Publier',exact:true});
    await submit.click();
    const confirmation = offer ? page.getByTestId('trade-lot-comparison') : page.getByText('Publier cette annonce ?');
    await confirmation.waitFor();
    await page.screenshot({path:resolve(visualDir,'A09b-'+kind+'-confirmation.png')});
    const version = (await trade(target,tokenBeta)).body.version;
    await page.evaluate(() => window.__cut());
    await page.waitForFunction(() => window.__realtimeStore.status !== 'connected');
    let picker, pickerIndex;
    if (offer) {
      picker = await createRealSession('Picker',idBeta,tokenBeta,port2);
      const pp = picker.page;
      await pp.locator('[data-ad-id="'+target+'"]').click();
      await pp.getByTestId('trade-offer-toggle-btn').click();
      await pp.getByTestId('offer-add-card-btn').click();
      await pp.locator('dialog[open] img').last().click();
      await pp.getByTestId('offer-copy-dialog').locator('tbody tr:not([aria-disabled="true"])').last().waitFor();
      pickerIndex = await pp.getByTestId('offer-copy-dialog').locator('tbody tr:not([aria-disabled="true"])').last().evaluate(row=>row.sectionRowIndex);
      await pp.evaluate(()=>window.__cut());
      await pp.waitForFunction(()=>window.__realtimeStore.status!=='connected');
      await pp.evaluate(()=>{
        window.__inventoryGate = new Promise(resolve=>window.__releaseOld=resolve);
        window.__resume();
      });
      // Hold the real, still-free inventory response while another subscription is opened.
      await pp.waitForFunction(()=>window.__inventoryWaiting);
      await pp.evaluate(()=>{window.__inventoryGate=null; window.__cut();});
      await pp.waitForFunction(()=>window.__realtimeStore.status!=='connected');
    }
    const beforeSql=await getMetrics(port2);
    assert.equal(beforeSql.targetVersion,version);
    await remote.page.evaluate(async card=>{
      const op=await window.__marketApi('/inazuma/market/operations',{method:'POST',body:'{}'});
      await window.__marketApi('/inazuma/market/trades',{method:'POST',body:JSON.stringify({
        operationId:op.operationId,cards:[card],durationMinutes:30,anonymous:false,wishes:[],
      })});
    },card);
    const afterSql=await getMetrics(port2);
    assert.equal(afterSql.latestLockedCopy,card);
    assert.equal(afterSql.targetVersion,version);
    assert.equal(afterSql.relayState,'CONNECTED');
    if (picker) {
      await picker.page.evaluate(()=>window.__resume());
      await picker.page.getByTestId('offer-copy-dialog').locator('tbody tr').nth(pickerIndex).filter({hasText:/verrouill/i}).waitFor();
      assert.equal(await picker.page.getByTestId('offer-copy-dialog').locator('tbody tr').nth(pickerIndex).getAttribute('aria-disabled'),'true');
      const beforeLate=await picker.page.evaluate(()=>window.__httpCalls.filter(c=>c.endpoint.endsWith('/inventory')).length);
      await picker.page.evaluate(()=>window.__releaseOld());
      await picker.page.waitForFunction(n=>window.__httpCalls.filter(c=>c.endpoint.endsWith('/inventory')).length>n,beforeLate);
      await picker.page.evaluate(()=>new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve))));
      assert.match(await picker.page.getByTestId('offer-copy-dialog').locator('tbody tr').nth(pickerIndex).innerText(),/verrouill/i);
      await picker.page.screenshot({path:resolve(visualDir,'A09b-selecteur.png')});
      await picker.ctx.close();
    }
    assert.equal((await trade(target,tokenBeta)).body.version,version);
    const start = await page.evaluate(() => window.__httpCalls.length);
    const posts = [];
    page.on('request',req => { if(req.method()==='POST') posts.push(new URL(req.url()).pathname); });
    await page.evaluate(() => {
      window.__inventoryGate = new Promise(resolve => window.__allowInventory=resolve);
      window.__resume();
    });
    await page.waitForFunction(() => window.__inventoryWaiting);
    assert.ok(!await confirmation.isVisible() || await page.getByTestId('confirm-dialog-confirm').isDisabled());
    await page.evaluate(() => window.__allowInventory());
    await confirmation.waitFor({state:'hidden',timeout:3000});
    await selected.filter({hasText:/verrouill|indisponible/i}).waitFor();
    const blocked = await selected.innerText();
    const calls = await page.evaluate(n => window.__httpCalls.slice(n).map(c=>c.endpoint),start);
    results.push({kind,card,target,version,sql:[beforeSql.targetVersion,afterSql.targetVersion,afterSql.latestLockedCopy],confirmationOpen:await confirmation.isVisible(),blocked,calls,posts:[...posts]});
    await page.screenshot({path:resolve(visualDir,'A09b-'+kind+'-reconnexion.png')});
    assert.ok(await submit.isDisabled());
    if (offer) {
      await selected.click();
      await page.getByTestId('offer-add-card-btn').click();
      await page.locator('dialog[open] img').first().click();
      await page.locator('dialog[open] tbody tr:not([aria-disabled="true"])').last().click();
      await page.getByRole('button',{name:/Terminer/}).click();
      const replacement = await selected.getAttribute(attr);
      await submit.click();
      await confirmation.waitFor();
      await page.evaluate(()=>{window.__failInventory=true;window.__cut();});
      await page.waitForFunction(()=>window.__realtimeStore.status!=='connected');
      await page.evaluate(()=>window.__resume());
      const retryOffer = page.getByRole('button',{name:'Réessayer',exact:true});
      await retryOffer.waitFor();
      assert.equal(await confirmation.count(),0);
      assert.equal(await submit.count(),0);
      await retryOffer.click();
      await selected.waitFor();
      assert.equal(await selected.getAttribute(attr),replacement);
      await submit.waitFor();
      await page.waitForFunction(()=>!document.querySelector('[data-testid="offer-submit-btn"]')?.disabled);
      await submit.click();
      await confirmation.waitFor();
      const completedOffer = page.waitForResponse(r=>r.request().method()==='POST' && r.url().endsWith('/trades/'+target+'/offers'));
      await page.getByTestId('confirm-dialog-confirm').click();
      assert.equal((await completedOffer).status(),200);
      assert.equal(posts.filter(path=>path.endsWith('/trades/'+target+'/offers')).length,1);
    } else {
      await selected.click();
      await page.getByRole('button',{name:/＋ Carte/}).click();
      await page.locator('dialog[open] img').first().click();
      if (await page.locator('dialog[open] tbody').count()) {
        await page.locator('dialog[open] tbody tr:not([aria-disabled="true"])').last().click();
        await page.getByRole('button',{name:/Terminer/}).click();
      }
      await submit.click();
      await confirmation.waitFor();
      const replacement = await selected.getAttribute(attr);
      const n = await page.evaluate(()=>window.__httpCalls.length);
      await page.evaluate(()=>window.__cut());
      await page.waitForFunction(()=>window.__realtimeStore.status!=='connected');
      await page.evaluate(()=>window.__resume());
      await page.waitForFunction(n=>window.__httpCalls.slice(n).some(c=>c.endpoint.endsWith('/inventory')),n);
      assert.equal(await selected.getAttribute(attr),replacement);
      assert.equal(await page.getByLabel(/Durée/).inputValue(),'00:45');
      assert.ok(await page.getByLabel('Publier anonymement').isChecked());
      assert.equal(await confirmation.count(),0);
      await submit.click();
      await confirmation.waitFor();
      await page.evaluate(()=>{window.__failInventory=true;window.__cut();});
      await page.waitForFunction(()=>window.__realtimeStore.status!=='connected');
      await page.evaluate(()=>window.__resume());
      await page.getByTestId('publish-retry-read').waitFor();
      assert.equal(await confirmation.count(),0);
      assert.ok(await submit.isDisabled());
      await page.getByTestId('publish-retry-read').click();
      assert.equal(await selected.getAttribute(attr),replacement);
      await submit.click();
      await confirmation.waitFor();
      const completed = page.waitForResponse(r=>r.request().method()==='POST' && r.url().endsWith('/market/trades'));
      await page.getByTestId('confirm-dialog-confirm').click();
      assert.equal((await completed).status(),200);
      assert.equal(posts.filter(path=>path.endsWith('/market/trades')).length,1);
    }
    await ctx.close();
  }
  await remote.ctx.close();
  writeFileSync(resolve(visualDir,'a09b.json'),JSON.stringify(results,null,2));
  for (const r of results) {
    assert.equal(r.confirmationOpen,false,r.kind);
    assert.match(r.blocked,/verrouill|indisponible/i);
    assert.equal(r.calls.filter(x=>x.endsWith('/inventory')).length,1);
    assert.ok(!r.posts.some(x=>/\/(offers|trades|auctions)$/.test(x)));
  }
  for (const [name,client] of Object.entries({alpha,delta,betaDev1})) await snapshot(name,client.page);
  const m1 = await getMetrics(port1);
  const m2 = await getMetrics(port2);

  writeFileSync(
    resolve(visualDir, 'real-ktor-index.json'),
    JSON.stringify({ visuals: visualsIndex, timeline, metrics: { ktor1: m1, ktor2: m2 }, sseCount: sseAuditLog.length }, null, 2),
    'utf8',
  );

  assert.equal(pageErrors.length, 0, `Page errors: ${pageErrors.join('; ')}`);
  assert.equal(consoleErrors.length, 0, `Console errors: ${consoleErrors.join('; ')}`);

  await alpha.ctx.close();
  await betaDev1.ctx.close();
  await delta.ctx.close();

  // Populate both personal tabs beyond the first page with real local commands.
  const alertTrade = await publishCopy(tokenAlpha,'118',240);
  async function favorite(token,id) {
    const operationId=(await callKtor(port1,token,'/inazuma/market/operations',{method:'POST',body:'{}'})).body.operationId;
    assert.equal((await callKtor(port1,token,'/inazuma/market/ads/'+id+'/favorite',{method:'POST',body:JSON.stringify({operationId,favorite:true})})).status,200);
  }

  const own=await createRealSession('SellerAlerts',idAlpha,tokenAlpha,port2);
  const sp=own.page;
  await sp.getByTestId('tab-MY_ADS').click();
  await sp.waitForFunction(()=>window.__marketStore.tabMemory.MY_ADS.slots.length===24);
  assert.equal(await sp.locator('[data-ad-id="'+alertTrade+'"]').count(),0);
  assert.equal(await sp.getByTestId('tab-diode-MY_ADS').count(),0);
  await mutate(alertTrade,tokenGamma,'/offers',{version:'1',cards:['39']});
  await sp.getByTestId('tab-diode-MY_ADS').waitFor();
  assert.equal(await sp.locator('[data-ad-id="'+alertTrade+'"]').count(),0);
  assert.equal((await callKtor(port1,tokenAlpha,'/inazuma/market/notices')).body.notices.length,0);
  await sp.screenshot({path:resolve(visualDir,'diode-vendeur.png')});
  await sp.getByTestId('market-sort').selectOption('TIME_DESC');
  await sp.locator('[data-ad-id="'+alertTrade+'"]').click();
  await sp.getByTestId('trade-detail-content').waitFor();
  assert.ok(await sp.getByTestId('tab-diode-MY_ADS').isVisible());
  const first=(await trade(alertTrade,tokenAlpha)).body.offers[0];
  await mutate(alertTrade,tokenAlpha,'/offers/'+first.id+'/validate',{version:'2',offerVersion:first.version});
  await sp.getByTestId('tab-diode-MY_ADS').waitFor({state:'hidden'});
  await mutate(alertTrade,tokenFifth,'/offers',{version:'3',cards:['54']});
  await mutate(alertTrade,tokenDelta,'/offers',{version:'4',cards:['47']});
  const pending=sp.getByTestId('trade-section-toggle-PENDING'), validated=sp.getByTestId('trade-section-toggle-VALIDATED');
  await pending.click();
  await validated.click();
  const expanded=await Promise.all([pending,validated].map(x=>x.getAttribute('aria-expanded')));
  const anchor=await sp.evaluate(()=>[scrollY,document.querySelector('[data-testid="market-grid"]').getBoundingClientRect().top]);
  const offers=(await trade(alertTrade,tokenAlpha)).body.offers;
  const rejected=offers.find(o=>o.username==='Delta');
  await mutate(alertTrade,tokenAlpha,'/offers/'+rejected.id+'/reject',{version:'5',offerVersion:rejected.version});
  await sp.getByTestId('trade-section-toggle-REJECTED').waitFor();
  assert.deepEqual(await Promise.all([pending,validated].map(x=>x.getAttribute('aria-expanded'))),expanded);
  assert.deepEqual(await sp.evaluate(()=>[scrollY,document.querySelector('[data-testid="market-grid"]').getBoundingClientRect().top]),anchor);
  const current=(await trade(alertTrade,tokenAlpha)).body;
  assert.equal(current.state,'ACTIVE');
  assert.equal(current.offers.find(o=>o.id===rejected.id).state,'REJECTED');
  assert.ok(current.offers.some(o=>o.state==='PENDING' && o.canValidate && o.canReject));
  const survivor=current.offers.find(o=>o.state==='PENDING');
  if (await pending.getAttribute('aria-expanded')==='false') await pending.click();
  await sp.getByTestId('trade-offer-preview-'+survivor.id).hover();
  await sp.getByTestId('offer-action-validate-'+survivor.id).waitFor();
  await sp.getByTestId('offer-action-reject-'+survivor.id).waitFor();
  await sp.screenshot({path:resolve(visualDir,'refus-individuel.png')});
  await snapshot('SellerAlerts',sp);
  await own.ctx.close();
  await mutate(alertTrade,tokenAlpha,'/cancel',{version:current.version});
  const alertAuction='30';
  for(let id=6;id<=30;id++) await auction(tokenDelta,'/'+id+'/bids',{version:'1',amount:'20',anonymous:false});
  await favorite(tokenDelta,alertAuction);
  const actor=await createRealSession('ParticipantAlerts',idDelta,tokenDelta,port2);
  const ap=actor.page;
  await ap.getByTestId('tab-MY_OFFERS').click();
  await ap.waitForFunction(()=>window.__marketStore.tabMemory.MY_OFFERS.slots.length===24);
  assert.equal(await ap.locator('[data-ad-id="30"]').count(),0);
  assert.equal(await ap.getByTestId('tab-diode-MY_OFFERS').count(),0);
  await auction(tokenFifth,'/30/bids',{version:'2',amount:'25',anonymous:false});
  const diode=ap.getByTestId('tab-diode-MY_OFFERS');
  await diode.waitFor();
  assert.equal(await ap.locator('[data-ad-id="30"]').count(),0);
  assert.equal((await callKtor(port1,tokenDelta,'/inazuma/market/notices')).body.notices.length,0);
  await ap.screenshot({path:resolve(visualDir,'diode-participant.png')});
  await ap.getByTestId('tab-FAVORITES').click();
  await ap.locator('[data-ad-id="30"]').click();
  await ap.getByTestId('auction-detail-content').waitFor();
  await diode.waitFor({state:'hidden'});
  await ap.getByTestId('close-detail').click();
  await auction(tokenDelta,'/30/bids',{version:'3',amount:'30',anonymous:false});
  await auction(tokenFifth,'/30/bids',{version:'4',amount:'35',anonymous:false});
  await diode.waitFor();
  for(const [id,token] of [[idGamma,tokenGamma],[idDelta,tokenDelta]]) {
    await ap.evaluate(([id,token])=>window.__switchFixtureAccount(id,token),[id,token]);
    await ap.waitForFunction(id=>window.__marketStore.accountId===id && window.__realtimeStore.status==='connected',id);
    if(id===idGamma) await diode.waitFor({state:'hidden'}); else await diode.waitFor();
  }
  await snapshot('ParticipantAlerts',ap);
  await actor.ctx.close();
  assert.equal((await callKtor(port1,tokenDelta,'/inazuma/market/balance')).body.lockedGold,'480');
  assert.equal((await callKtor(port1,tokenFifth,'/inazuma/market/balance')).body.lockedGold,'35');
  const seeded = await fetch('http://127.0.0.1:'+port1+'/test-control/recap-stock',{method:'POST'});
  assert.equal(seeded.status,200);
  const original = await seeded.json();
  const delayed = await createRealSession('Recap101',idBeta,tokenBeta,port2,'/inazuma/home');
  const rp = delayed.page;
  await rp.evaluate(() => {window.__mountGate = new Promise(resolve=>window.__allowMount=resolve);});
  await rp.getByTestId('home-market-button').click();
  await rp.waitForFunction(()=>window.__realtimeStore.recapNotices.length===101);
  assert.equal(await rp.getByTestId('market-recap-dialog').count(),0);
  await rp.evaluate(()=>window.__router.push('/inazuma/home'));
  await rp.waitForFunction(()=>!window.__realtimeStore.inMarket);
  await rp.evaluate(()=>window.__allowMount());
  assert.deepEqual(await rp.evaluate(()=>window.__ackAttempts ?? []),[]);
  assert.equal((await getMetrics(port1)).betaPending,101);
  const largeCost = await measureRecap(rp, 101);
  await rp.getByTestId('home-market-button').click();
  await rp.waitForFunction(()=>document.querySelectorAll('[data-recap-notice-id]').length===101);
  await largeCost();
  const rendered = await rp.locator('[data-recap-notice-id]').evaluateAll(nodes=>nodes.map(n=>n.dataset.recapNoticeId));
  await rp.waitForFunction(()=>window.__httpCalls.filter(c=>c.endpoint.endsWith('/notices/ack') && c.status===200).length===2);
  const batches = await rp.evaluate(()=>window.__ackAttempts);
  assert.deepEqual(batches.flat(),rendered);
  assert.deepEqual([...rendered].sort(),[...original].sort());
  assert.equal(new Set(rendered).size,101);
  assert.equal((await getMetrics(port1)).betaPending,0);
  await rp.screenshot({path:resolve(visualDir,'recap101.png')});
  writeFileSync(resolve(visualDir,'recap101.json'),JSON.stringify({rendered,batches,original}));
  await delayed.ctx.close();
  const allFrames = sseAuditLog.map(({session,rxMs,bytes,keepalive,payload}) => ({
    session, rxMs, bytes, keepalive, type: payload?.type, adId: payload?.adId, reason:payload?.reason, version: payload?.version,
  }));
  writeFileSync(resolve(visualDir,'audit.json'),JSON.stringify({phases,idle,httpAudit,frames:allFrames},null,2));
  assert.equal(pageErrors.length+consoleErrors.length,0);
  console.log('TIMELINE_JSON=' + JSON.stringify(timeline));
  console.log('METRICS_JSON=' + JSON.stringify({ ktor1: m1, ktor2: m2 }));
  console.log('Lot 09 REAL dual-instance Chrome realtime checks passed');
} finally {
  await browser.close();
  await server.close();
}
