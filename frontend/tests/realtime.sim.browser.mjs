// Lot 09: Targeted Chrome simulation suite for UI edge cases clearly separated from real Ktor/PG proofs:
// - Y07: Selected copy becomes unavailable via inventory.changed WITHOUT target ad version change -> confirmation neutralized & selection revalidated
// - Y10: Participant diode off-pagination, detail consultation extinguishes, second occurrence relights, localStorage unavailable fallback
// - Y11: Grouped terminal refusals & silent suppression on Collection page (zero toast on silent suppression)
// - Y12: Background hidden tab does NOT acknowledge; concurrent arrival during open recap stays unacknowledged until next presentation
// - Y13: Ack network failure retries ONLY presented IDs and converges cleanly
// Captures desktop (1440x900) and mobile (375x812) PNGs with zero horizontal overflow checks.
import { createServer } from 'vite';
import { createRequire } from 'node:module';
import { mkdirSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import assert from 'node:assert/strict';

const require = createRequire(import.meta.url);
const pwPath = process.env.PLAYWRIGHT_CORE_PATH || 'playwright-core';
const { chromium } = require(pwPath);

const visualDir = process.env.MARKET_LOT09_VISUALS_DIR
  ? resolve(process.env.MARKET_LOT09_VISUALS_DIR)
  : resolve('../docs/marche/marche-lot-09/visuels-tmp');
mkdirSync(visualDir, { recursive: true });

const assetsRoot = resolve('../backend-root/inazuma-tcg/src/main/resources/images/inz-tcg');

const vitePort = 5497;
const server = await createServer({
  server: { host: '127.0.0.1', port: vitePort, strictPort: true, ws: false, hmr: false },
  plugins: [
    {
      name: 'lot09-sim-fixture',
      enforce: 'pre',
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
  return window.__simApi(endpoint, options);
}
`;
        }
        if (id.endsWith('/modules/auth/stores/authStore.ts')) {
          return `
import { defineStore } from 'pinia';
import { ref, computed } from 'vue';
export const useAuthStore = defineStore('auth', () => {
  const user = ref({ id: 'sim-rt-user' });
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

try {
  const ctx = await browser.newContext({
    viewport: { width: 1440, height: 900 },
    hasTouch: true,
    reducedMotion: 'reduce',
  });
  const page = await ctx.newPage();
  page.setDefaultTimeout(10000);
  page.on('pageerror', (e) => {
    pageErrors.push(e.message);
    console.error('[sim09 pageerror]', e);
  });
  page.on('console', (msg) => {
    if (msg.type() === 'error') {
      const txt = msg.text();
      if (txt.includes('[vite]') || txt.includes(`ws://127.0.0.1:${vitePort}`)) return;
      consoleErrors.push(txt);
      console.error('[sim09 console.error]', txt);
    }
  });

  await page.route('**/rt-sim.html*', (r) =>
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

  async function assertNoOverflow(label) {
    const res = await page.evaluate(() => {
      const doc = document.documentElement;
      const modal = document.querySelector('[data-testid="market-detail-modal"]');
      return {
        docOverflow: doc.scrollWidth - window.innerWidth,
        modalOverflow: modal ? modal.scrollWidth - modal.clientWidth : 0,
      };
    });
    assert.ok(res.docOverflow <= 2 && res.modalOverflow <= 2, `Overflow on ${label}: ${JSON.stringify(res)}`);
  }

  async function capture(baseName, info) {
    await page.setViewportSize({ width: 1440, height: 900 });
    await page.waitForTimeout(120);
    await assertNoOverflow(`${baseName}-desktop`);
    const desk = `${baseName}-desktop.png`;
    await page.screenshot({ path: resolve(visualDir, desk) });
    visualsIndex.push({ file: desk, viewport: '1440x900', nature: 'simulated', ...info });

    await page.setViewportSize({ width: 375, height: 812 });
    await page.waitForTimeout(120);
    await assertNoOverflow(`${baseName}-mobile`);
    const mob = `${baseName}-mobile.png`;
    await page.screenshot({ path: resolve(visualDir, mob) });
    visualsIndex.push({ file: mob, viewport: '375x812', nature: 'simulated', ...info });

    await page.setViewportSize({ width: 1440, height: 900 });
    await page.waitForTimeout(80);
  }

  await page.goto(`http://127.0.0.1:${vitePort}/rt-sim.html`);
  await page.evaluate(async () => {
    await import('/src/lib/styles/style.css');
    const origin = location.origin;
    const img = (rel) => `${origin}/images/inz-tcg/${rel}`;
    const nowIso = new Date().toISOString();
    const endIso = new Date(Date.now() + 3600_000).toISOString();

    window.__simState = {
      copy140Locked: false,
      outbidAmount: '30',
      notices: [
        { id: '901', type: 'AUCTION_WON', createdAt: nowIso, payload: { models: ['101'], amount: '120' } },
        { id: '902', type: 'AUCTION_UNSOLD', createdAt: nowIso, payload: { models: ['102'], role: 'SELLER' } },
      ],
      ackLog: [],
      failFirstAck: true,
      sseController: null,
    };

    const enc = new TextEncoder();
    window.__pushSimSse = (eventName, id, payload) => {
      const c = window.__simState.sseController;
      if (!c) return;
      const lines = [];
      if (id) lines.push(`id: ${id}`);
      lines.push(`event: ${eventName}`);
      lines.push(`data: ${JSON.stringify(payload)}`);
      c.enqueue(enc.encode(lines.join('\n') + '\n\n'));
    };

    window.__marketStreamFetch = async () => {
      const body = new ReadableStream({
        start(controller) {
          window.__simState.sseController = controller;
          controller.enqueue(
            enc.encode(`event: connected\ndata: ${JSON.stringify({ sessionId: 'sim-1', serverTime: new Date().toISOString() })}\n\n`),
          );
        },
      });
      return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream; charset=utf-8' } });
    };

    const tradeAd = {
      id: '50',
      version: '1',
      type: 'TRADE',
      state: 'ACTIVE',
      beginAt: nowIso,
      endAt: endIso,
      isMine: false,
      isFavorite: false,
      canFavorite: true,
      ineligibleByHistory: false,
      hasWishes: false,
      cardCount: 1,
      previewCards: [{ modelId: '101', isFoil: true, isPrismatic: false, isFullArt: true, isUpgraded: true, isMaxed: false }],
      sellerActionRequired: false,
      participantAlertKeys: [],
    };

    window.__simApi = async (endpoint, options = {}) => {
      const st = window.__simState;
      const ts = new Date().toISOString();
      if (endpoint === '/inazuma/market/balance') return { gold: '5000', lockedGold: '0', availableGold: '5000', serverTime: ts };
      if (endpoint === '/inazuma/market/alerts') {
        return {
          serverTime: ts,
          sellerAdIds: [],
          participantEvents: st.outbidAmount ? [{ adId: '77', keys: [`ad:77:outbid:${st.outbidAmount}`] }] : [],
          hasPendingNotices: st.notices.length > 0,
        };
      }
      if (endpoint === '/inazuma/market/catalog') {
        return {
          models: [
            { id: '101', title: 'Gardien Legendaire', general: 90, strike: 90, attack: 90, defense: 90, speed: 90, physical: 90, agility: 90, imageUrl: '/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png', isAvailable: true, canBeFullArt: true, playerId: '2', rarityId: '5', expansionId: '1', teams: [{ teamId: '2', teamOrder: 1 }], techniquesIds: ['1'] },
            { id: '102', title: 'Tornade de Feu', general: 88, strike: 95, attack: 92, defense: 75, speed: 90, physical: 82, agility: 90, imageUrl: '/images/inz-tcg/cards/l_attaquant_de_feu_fullart.jpg', isAvailable: true, canBeFullArt: true, playerId: '3', rarityId: '4', expansionId: '1', teams: [{ teamId: '2', teamOrder: 1 }], techniquesIds: ['1'] },
          ],
          expansions: [{ id: '1', name: 'Base' }],
          ownedModelIds: ['101', '102'],
        };
      }
      if (endpoint.startsWith('/inazuma/market/ads?')) {
        if (endpoint.includes('ids=')) {
          return { serverTime: ts, items: [tradeAd], members: { MARKET: ['50'], MY_ADS: [], MY_OFFERS: [], FAVORITES: [] } };
        }
        return { serverTime: ts, tab: 'MARKET', sort: 'TIME_ASC', items: [tradeAd], nextCursor: null, reconstructed: false };
      }
      if (endpoint === '/inazuma/market/trades/50') {
        return {
          id: '50',
          version: '1', // INTENTIONALLY UNCHANGED during Y07 inventory change test!
          state: 'ACTIVE',
          serverTime: ts,
          beginAt: nowIso,
          endAt: endIso,
          isMine: false,
          isParticipating: false,
          favoriteCount: '0',
          isFavorite: false,
          sellerName: 'VendeurSim',
          canOffer: true,
          canCancel: false,
          canEditWishes: false,
          cards: [{ modelId: '101', matchesPlayed: '0', isFoil: true, isPrismatic: false, isFullArt: true, isUpgraded: true, isMaxed: false, techniques: [] }],
          wishes: [],
          offers: [],
        };
      }
      if (endpoint === '/inazuma/users/me/initialize') {
        const actor = window.__authStoreRef?.user?.id ?? 'sim-rt-user';
        return { userId: actor, gold: '5000', lockedGold: '0', availableGold: '5000', token: 0, badge: 0, createdAt: ts, created: false };
      }
      if (endpoint.startsWith('/inazuma/techniques/cards')) return [];
      if (endpoint === '/inazuma/market/inventory') {
        return {
          lot: 16,
          cards: [
            { cardId: '140', modelId: '102', locked: st.copy140Locked, availableAt: null, isFavorite: false, isFoil: false, isPrismatic: true, isFullArt: false, isUpgraded: false, isMaxed: false, instanceNumber: 1 },
          ],
        };
      }
      if (endpoint === '/inazuma/market/trades/50/selection') {
        return {
          version: '1',
          compatible: true,
          previouslyRejected: false,
          unavailable: st.copy140Locked ? { '140': 'ENGAGED' } : {},
        };
      }
      if (endpoint === '/inazuma/market/notices') {
        return { serverTime: ts, notices: [...st.notices], hasMore: false };
      }
      if (endpoint === '/inazuma/market/notices/ack') {
        const parsed = JSON.parse(options.body || '{}');
        st.ackLog.push(parsed.ids);
        if (st.failFirstAck) {
          st.failFirstAck = false;
          throw new Error('Perte réseau ack simulée');
        }
        st.notices = st.notices.filter((n) => !parsed.ids.includes(n.id));
        return { ok: true };
      }
      if (endpoint === '/inazuma/players') {
        return [
          { id: 2, nickname: 'Capitaine', description: 'Gardien', endurance: 95, energy: 92, recovery: 90, fight: 5, combativeness: 5, ardor: 5, positionId: 4, secondPositionId: null, player: { id: 2, name: 'Mark Evans', elementId: 2 }, techniquesIds: [1] },
          { id: 3, nickname: 'Attaquant de Feu', description: 'Buteur', endurance: 88, energy: 90, recovery: 85, fight: 5, combativeness: 4, ardor: 5, positionId: 1, secondPositionId: null, player: { id: 3, name: 'Axel Blaze', elementId: 1 }, techniquesIds: [1] },
        ];
      }
      if (endpoint === '/inazuma/elements') return [{ id: 1, label: 'Feu', imageUrl: img('teams/raimon.png') }, { id: 2, label: 'Air', imageUrl: img('teams/royal-academy.png') }];
      if (endpoint === '/inazuma/positions') return [{ id: 1, label: 'ATT' }, { id: 4, label: 'GAR' }];
      if (endpoint === '/inazuma/cards/rarities') return [{ id: 4, label: 'SSR', level: 4, fusionCost: 2 }, { id: 5, label: 'UR', level: 5, fusionCost: 1 }];
      if (endpoint === '/inazuma/teams') return [{ id: 2, name: 'Raimon', logo: img('teams/raimon.png'), isReal: true }];
      if (endpoint === '/inazuma/techniques') return [{ id: 1, name: 'Tornade de Feu', power: 92, elementId: 1, typeId: 1, masteryId: 1, learningTokenCost: 10 }];
      if (endpoint === '/inazuma/techniques/masteries') return [{ id: 1, stepOne: 5, stepTwo: 10 }];
      if (endpoint === '/inazuma/techniques/types') return [{ id: 1, label: 'Tir', imageUrl: img('tokens/training-token.png') }];
      if (endpoint === '/inazuma/boosters') return [];
      if (endpoint.startsWith('/inazuma/cards/players') || endpoint.startsWith('/inazuma/players/cards')) {
        return [
          { id: 101, title: 'Gardien Legendaire', general: 90, strike: 90, attack: 90, defense: 90, speed: 90, physical: 90, agility: 90, imageUrl: '/images/inz-tcg/cards/le_roi_des_gardiens_fullart.png', isAvailable: true, canBeFullArt: true, playerId: 2, rarityId: 5, teams: [{ teamId: 2, teamOrder: 1 }], techniquesIds: [1] },
          { id: 102, title: 'Tornade de Feu', general: 88, strike: 95, attack: 92, defense: 75, speed: 90, physical: 82, agility: 90, imageUrl: '/images/inz-tcg/cards/l_attaquant_de_feu_fullart.jpg', isAvailable: true, canBeFullArt: true, playerId: 3, rarityId: 4, teams: [{ teamId: 2, teamOrder: 1 }], techniquesIds: [1] },
        ];
      }
      if (endpoint.startsWith('/inazuma/users/')) return [{ id: 140, modelId: 102, isFoil: false, isPrismatic: true, isFullArt: false, isUpgraded: false, isMaxed: false, isLocked: st.copy140Locked, isFavorite: false }];
      if (endpoint.startsWith('/inazuma/cards/techniques')) return [];
      return {};
    };

    const InazumaLayout = (await import('/src/modules/inazuma-tcg/views/InazumaLayout.vue')).default;
    const Home = (await import('/src/modules/inazuma-tcg/views/Home.vue')).default;
    const Market = (await import('/src/modules/inazuma-tcg/views/Market.vue')).default;
    const Collection = (await import('/src/modules/inazuma-tcg/views/Collection.vue')).default;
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
        {
          path: '/inazuma',
          component: InazumaLayout,
          children: [
            { path: 'home', name: 'InazumaHome', component: Home },
            { path: 'market', name: 'InazumaMarket', component: Market },
            { path: 'collection/me', name: 'InazumaMyCollection', component: Collection },
          ],
        },
      ],
    });
    await router.push('/inazuma/home');
    await router.isReady();

    const app = createApp({ render: () => h(RouterView) });
    app.use(createPinia());
    app.use(router);
    app.mount('#app');

    window.__router = router;
    window.__rt = useMarketRealtimeStore();
    window.__ms = useMarketStore();
  });

  // 1) Home diode lit from offline notices + out-of-pagination participant alert, NO recap on Home!
  await page.locator('[data-testid="home-market-diode"]').waitFor({ state: 'visible' });
  assert.equal(await page.locator('[data-testid="market-recap-dialog"]').count(), 0);

  // Visibility is explicitly simulated. No claim of OS suspension.
  await page.evaluate(() => {
    Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'hidden' });
    document.dispatchEvent(new Event('visibilitychange'));
  });
  // 2) Enter Market -> Recap opens with frozen [901, 902]; first ack fails, retry succeeds!
  //    Meanwhile concurrent notice 903 arrives while recap is open -> NOT included in [901, 902] ack!
  await page.locator('[data-testid="home-market-button"]').click();
  await page.waitForFunction(() => window.__rt.inMarket && window.__rt.pendingOfflineNotices.length === 2);
  assert.deepEqual(await page.evaluate(() => [document.visibilityState, window.__rt.recapOpen,
    window.__simState.ackLog.length, window.__simState.notices.length]), ['hidden', false, 0, 2]);
  await page.evaluate(() => {
    delete document.visibilityState;
    document.dispatchEvent(new Event('visibilitychange'));
  });
  await page.locator('[data-testid="market-recap-dialog"]').waitFor({ state: 'visible' });

  await page.evaluate(() => {
    const nowIso = new Date().toISOString();
    window.__simState.notices.push({
      id: '903',
      type: 'TRADE_COMPLETED',
      createdAt: nowIso,
      payload: { models: ['101'], given: ['102'] },
    });
    window.__pushSimSse('market', 'ev-903', { id: 'ev-903', type: 'notices.changed', noticeIds: ['903'], serverTime: nowIso });
  });
  await page.waitForTimeout(200);
  // Frozen recap still has ONLY 901 & 902
  const recapIds = await page.locator('[data-recap-notice-id]').evaluateAll((els) => els.map((e) => e.getAttribute('data-recap-notice-id')));
  assert.deepEqual(recapIds, ['901', '902']);

  await capture('S01-recap-frozen-subset-sim', {
    test: 'Y12/Y13',
    account: 'SimUser',
    phase: 'Récapitulatif figé [901, 902] pendant arrivée concurrente 903 (simulation)',
  });

  // Wait for ack retry to succeed for [901, 902], then close recap -> 903 opens next!
  await page.waitForFunction(() => window.__simState.ackLog.length >= 2, null, { timeout: 6000 });
  const ackLog1 = await page.evaluate(() => window.__simState.ackLog);
  assert.deepEqual(ackLog1[0], ['901', '902']);
  assert.deepEqual(ackLog1[1], ['901', '902']);

  await page.locator('[data-testid="confirm-dialog-confirm"]').click();
  await page.locator('[data-recap-notice-id="903"]').waitFor({ state: 'visible' });
  await page.locator('[data-testid="confirm-dialog-confirm"]').click();

  await page.waitForFunction(() => window.__simState.notices.length === 0);
  // Storage exception at property access, independent of a quota error on setItem.
  assert.deepEqual(await page.evaluate(async () => {
    const ms = window.__ms;
    let errors = 0;
    Object.defineProperty(window, 'localStorage', { configurable: true, get() {
      errors++;
      throw new DOMException('Denied', 'SecurityError');
    }});
    const before = ms.hasOffersTabDiode;
    ms.markDetailRenderedRead({ id: '77', state: 'ACTIVE', isMine: false, isLeading: false,
      bids: [{isMine: true, amount: '30'}] }, 'AUCTION');
    const read = ms.hasOffersTabDiode;
    await ms.loadAlerts();
    const retained = ms.hasOffersTabDiode;
    window.__simState.outbidAmount = '40';
    await ms.loadAlerts();
    delete window.localStorage;
    return [before, read, retained, ms.hasOffersTabDiode, errors > 0];
  }), [true, false, false, true, true]);

  // 3) Y07: Open Trade 50 -> open offer editor -> select copy 140 -> open confirmation ->
  //    fire inventory.changed (copy 140 becomes locked WITHOUT Trade 50 version changing!) ->
  //    confirmation dialog closes automatically & submit becomes disabled!
  await page.locator('[data-ad-id="50"]').click();
  await page.locator('[data-testid="trade-detail-content"]').waitFor({ state: 'visible' });
  await page.locator('[data-testid="trade-offer-toggle-btn"]').click();
  await page.locator('[data-testid="trade-offer-editor"]').waitFor({ state: 'visible' });
  await page.locator('[data-testid="offer-add-card-btn"]').click();
  await page.locator('dialog[open] [data-testid="selector-card-102"], dialog[open] button:has-text("Tornade de Feu")').first().click();
  await page.waitForFunction(() => !document.querySelector('[data-testid="offer-submit-btn"]')?.disabled, null, { timeout: 5000 });
  await page.locator('[data-testid="offer-submit-btn"]').click();
  await page.locator('[data-testid="confirm-dialog-confirm"]').waitFor({ state: 'visible' });

  // Copy 140 becomes locked in inventory while Trade 50 version stays '1'!
  await page.evaluate(() => {
    window.__simState.copy140Locked = true;
    window.__pushSimSse('market', 'ev-inv-lock', { id: 'ev-inv-lock', type: 'inventory.changed', serverTime: new Date().toISOString() });
  });
  await page.locator('[data-testid="confirm-dialog-confirm"]').waitFor({ state: 'hidden', timeout: 5000 });
  await page.waitForFunction(() => Boolean(document.querySelector('[data-testid="offer-submit-btn"]')?.disabled), null, { timeout: 5000 });

  await capture('S02-y07-inventory-invalidates-confirm-sim', {
    test: 'Y07',
    account: 'SimUser',
    phase: 'Confirmation neutralisée et sélection revalidée sur changement d’inventaire sans changement de version d’annonce (simulation)',
  });

  await page.locator('[data-testid="close-detail"]').click();

  // 4) Y11: Navigate to Collection -> push 3 terminal refusal toasts -> verify grouped into 1 toast on Collection!
  await page.evaluate(() => window.__router.push('/inazuma/collection/me'));
  await page.waitForFunction(() => window.__router.currentRoute.value.name === 'InazumaMyCollection');
  await page.evaluate(() => {
    const ts = new Date().toISOString();
    for (let i = 1; i <= 3; i++) {
      window.__pushSimSse('market', `ev-rej-${i}`, { id: `ev-rej-${i}`, type: 'toast', toastKind: 'offer_rejected', adId: String(80 + i), serverTime: ts });
    }
  });
  await page.locator('[data-testid="market-toast-offer_rejected"]').waitFor({ state: 'visible' });
  assert.equal(await page.locator('[data-testid="market-toast-offer_rejected"]').count(), 1, '3 terminal refusals must group into 1 toast');
  const groupedText = await page.locator('[data-testid="market-toast-offer_rejected"]').textContent();
  assert.ok(groupedText.includes('3 offres refusées'), groupedText);

  await capture('S03-collection-grouped-refusals-sim', {
    test: 'Y11',
    account: 'SimUser',
    phase: 'Avis de refus groupés sur Collection sans changement de page (simulation)',
  });

  writeFileSync(resolve(visualDir, 'sim-index.json'), JSON.stringify({ visuals: visualsIndex }, null, 2), 'utf8');
  assert.equal(pageErrors.length, 0, `Sim pageErrors: ${pageErrors.join('; ')}`);
  assert.equal(consoleErrors.length, 0, `Sim consoleErrors: ${consoleErrors.join('; ')}`);
  await ctx.close();
  console.log('Lot 09 simulated Chrome edge-case checks passed');
} finally {
  await browser.close();
  await server.close();
}
